package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.AppearanceUploadStage
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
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
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BodyShapeStudioPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun discardAfterStudioEditRestoresSavedWearableAndResumesAppearanceUpdates() {
        val selfId = UUID.fromString("22222222-3333-4444-5555-666666666611")
        val wornShapeId = UUID.fromString("22222222-3333-4444-5555-666666666612")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val dirtyTransitions = mutableListOf<Boolean>()
        val controller = AppearanceDraftController(setSessionEditingDirty = { dirtyTransitions += it })

        val serverShape = LLWearable.createDefault(WearableType.SHAPE, name = "Baseline Shape")
            .withSliderNormalized(heightSpec, 0.3f)
        val initialParams = serverShape.applyToVisualParams(VisualParams.defaultParams())
        controller.bindSelfId(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )

        // Edit in Studio (with null placeholder key) -> open Appearance -> load -> Discard.
        val _ = controller.onSliderChanged(heightSpec, 0.92f)
        controller.onWearableLoaded(WearableType.SHAPE, serverShape, wornShapeId)
        assertTrue(controller.state.value.isSlotDirty(WearableType.SHAPE, wornShapeId))
        assertEquals(listOf(true), dirtyTransitions)

        val discarded = controller.onWearableDiscarded(WearableType.SHAPE, wornShapeId)
        assertFalse(discarded.hasAnyDirty)
        assertFalse(discarded.isSlotDirty(WearableType.SHAPE, wornShapeId))
        assertTrue(discarded.dirtySlots.isEmpty())
        assertEquals(initialParams[VisualParams.IDX_HEIGHT], discarded.params[VisualParams.IDX_HEIGHT])
        assertEquals(
            0.3f,
            discarded.activeWearableFor(WearableType.SHAPE, wornShapeId)!!.readSliderNormalized(heightSpec),
            0.02f,
        )
        assertEquals(listOf(true, false), dirtyTransitions)

        // Server appearance updates resume after Discard.
        val nextServerParams = VisualParams.writeSlider(discarded.params, heightSpec, 0.7f)
        controller.onAppearanceUpdate(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = nextServerParams, revision = 2L),
        )
        assertEquals(nextServerParams[VisualParams.IDX_HEIGHT], controller.state.value.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun saveAsNewShapeRekeysDraftMapsInBothEditors() {
        val selfId = UUID.fromString("22222222-3333-4444-5555-666666666621")
        val oldShapeId = UUID.fromString("22222222-3333-4444-5555-666666666622")
        val newShapeId = UUID.fromString("22222222-3333-4444-5555-666666666623")
        val studioNewShapeId = UUID.fromString("22222222-3333-4444-5555-666666666624")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val dirtyTransitions = mutableListOf<Boolean>()
        val controller = AppearanceDraftController(setSessionEditingDirty = { dirtyTransitions += it })

        val originalShape = LLWearable.createDefault(WearableType.SHAPE, name = "Read-Only Shape")
            .withSliderNormalized(heightSpec, 0.5f)
        val initialParams = originalShape.applyToVisualParams(VisualParams.defaultParams())
        controller.bindSelfId(
            selfId,
            AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHAPE, originalShape, oldShapeId)

        // 1. Edit in Studio, then Save as New Shape via AppearanceEditorTab (onWearableSaved with newItemId).
        val _ = controller.onSliderChanged(heightSpec, 0.8f, itemId = oldShapeId)
        val editedCopy = controller.state.value.activeWearableFor(WearableType.SHAPE, oldShapeId)!!.copy(name = "My New Shape")
        controller.onWearableSaved(
            slot = WearableType.SHAPE,
            savedWearable = editedCopy,
            itemId = oldShapeId,
            newItemId = newShapeId,
        )

        val afterAppearanceSaveAs = controller.state.value
        assertFalse(afterAppearanceSaveAs.hasAnyDirty)
        assertEquals(setOf(WearableType.SHAPE to newShapeId), afterAppearanceSaveAs.wearableLoadStates.keys)
        assertEquals(setOf(WearableType.SHAPE to newShapeId), afterAppearanceSaveAs.savedWearables.keys)
        assertEquals(setOf(WearableType.SHAPE to newShapeId), afterAppearanceSaveAs.draftWearables.keys)
        assertTrue(afterAppearanceSaveAs.dirtySlots.isEmpty())
        assertNull(afterAppearanceSaveAs.activeWearableFor(WearableType.SHAPE, oldShapeId))
        assertEquals("My New Shape", afterAppearanceSaveAs.activeWearableFor(WearableType.SHAPE, newShapeId)?.name)
        assertEquals(listOf(true, false), dirtyTransitions)

        // 2. Continue editing in Studio under newShapeId, then Save as New Shape via BodyShapeStudio sync collector.
        val _ = controller.onSliderChanged(heightSpec, 0.65f, itemId = newShapeId)
        assertTrue(controller.state.value.isSlotDirty(WearableType.SHAPE, newShapeId))
        assertFalse(controller.state.value.isSlotDirty(WearableType.SHAPE, oldShapeId))
        controller.onSyncStarted()
        controller.onSyncStateChanged(AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedNewShapeSynced("My Shape")), shapeItemId = studioNewShapeId)

        val afterStudioSaveAs = controller.state.value
        assertFalse(afterStudioSaveAs.hasAnyDirty)
        assertEquals(setOf(WearableType.SHAPE to studioNewShapeId), afterStudioSaveAs.wearableLoadStates.keys)
        assertEquals(setOf(WearableType.SHAPE to studioNewShapeId), afterStudioSaveAs.savedWearables.keys)
        assertEquals(setOf(WearableType.SHAPE to studioNewShapeId), afterStudioSaveAs.draftWearables.keys)
        assertTrue(afterStudioSaveAs.dirtySlots.isEmpty())
        assertNull(afterStudioSaveAs.activeWearableFor(WearableType.SHAPE, newShapeId))
        assertEquals(
            0.65f,
            afterStudioSaveAs.activeWearableFor(WearableType.SHAPE, studioNewShapeId)!!.readSliderNormalized(heightSpec),
            0.02f,
        )
        assertEquals(listOf(true, false, true, false), dirtyTransitions)
    }

    @Test
    fun multiLayerClothingDraftsRemainIsolatedAcrossLoadEditSaveAndDiscard() {
        val shirtLayerA = UUID.fromString("22222222-3333-4444-5555-666666666631")
        val shirtLayerB = UUID.fromString("22222222-3333-4444-5555-666666666632")
        val shirtCopyA = UUID.fromString("22222222-3333-4444-5555-666666666633")
        val texA = UUID.fromString("22222222-3333-4444-5555-666666666634")
        val texB = UUID.fromString("22222222-3333-4444-5555-666666666635")

        val baseShirtA = LLWearable.createDefault(WearableType.SHIRT, name = "Base Tee")
        val baseShirtB = LLWearable.createDefault(WearableType.SHIRT, name = "Over Shirt")
        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SHIRT, baseShirtA, shirtLayerA)
            .onWearableLoaded(WearableType.SHIRT, baseShirtB, shirtLayerB)

        // Edit layer A; layer B must stay clean and untouched.
        val editedA = baseShirtA.withTexture(AvatarTextureSlots.UPPER_SHIRT, texA)
        state = state.onWearableEdited(WearableType.SHIRT, editedA, state.params, shirtLayerA)
        assertTrue(state.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertFalse(state.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertFalse("Multi-layer null query must not match non-null dirty layer", state.isSlotDirty(WearableType.SHIRT, null))
        assertEquals(texA, state.activeWearableFor(WearableType.SHIRT, shirtLayerA)?.textures?.get(AvatarTextureSlots.UPPER_SHIRT))
        assertNull(state.activeWearableFor(WearableType.SHIRT, shirtLayerB)?.textures?.get(AvatarTextureSlots.UPPER_SHIRT))

        // Edit layer B and discard layer B; layer A must keep its dirty draft.
        val editedB = baseShirtB.withTexture(AvatarTextureSlots.UPPER_SHIRT, texB)
        state = state.onWearableEdited(WearableType.SHIRT, editedB, state.params, shirtLayerB)
        state = state.onWearableDiscarded(WearableType.SHIRT, shirtLayerB)
        assertFalse(state.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertTrue(state.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertEquals(texA, state.activeWearableFor(WearableType.SHIRT, shirtLayerA)?.textures?.get(AvatarTextureSlots.UPPER_SHIRT))

        // Save layer A as a copy; layer B loadState, saved, and draft must stay intact.
        val savedCopyA = editedA.copy(name = "Base Tee (Copy)")
        state = state.onWearableSaved(WearableType.SHIRT, savedCopyA, itemId = shirtLayerA, newItemId = shirtCopyA)
        assertFalse(state.hasAnyDirty)
        assertNull(state.activeWearableFor(WearableType.SHIRT, shirtLayerA))
        assertEquals("Base Tee (Copy)", state.activeWearableFor(WearableType.SHIRT, shirtCopyA)?.name)
        assertEquals("Over Shirt", state.activeWearableFor(WearableType.SHIRT, shirtLayerB)?.name)
        assertTrue(state.loadStateFor(WearableType.SHIRT, shirtLayerB) is WearableLoadState.Loaded)
    }

    @Test
    fun multiLayerDiscardPreservesDirtySiblingVisualParamsAndSkipsMissingDrafts() {
        val shirtLayerA = UUID.fromString("22222222-3333-4444-5555-666666666641")
        val shirtLayerB = UUID.fromString("22222222-3333-4444-5555-666666666642")
        val missingDraftLayer = UUID.fromString("22222222-3333-4444-5555-666666666643")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]

        val baseShirtA = LLWearable.createDefault(WearableType.SHIRT, name = "Base Tee")
            .withSliderNormalized(sleeveSpec, 0.25f)
            .withSliderNormalized(bottomSpec, 0.40f)
        val baseShirtB = LLWearable.createDefault(WearableType.SHIRT, name = "Over Shirt")
            .withSliderNormalized(sleeveSpec, 0.25f)
            .withSliderNormalized(bottomSpec, 0.40f)

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SHIRT, baseShirtA, shirtLayerA)
            .onWearableLoaded(WearableType.SHIRT, baseShirtB, shirtLayerB)
        val initialBaseline = requireNotNull(state.baselineParams)
        val baselineSleeveByte = initialBaseline[sleeveSpec.paramIndex]
        val baselineBottomByte = initialBaseline[bottomSpec.paramIndex]

        // Edit Sleeve Length on layer A and Bottom Length on layer B.
        val editedA = baseShirtA.withSliderNormalized(sleeveSpec, 0.90f)
        val paramsAfterA = VisualParams.writeSlider(state.params, sleeveSpec, 0.90f)
        state = state.onWearableEdited(WearableType.SHIRT, editedA, paramsAfterA, shirtLayerA)
        val editedSleeveByte = state.params[sleeveSpec.paramIndex]

        val editedB = baseShirtB.withSliderNormalized(bottomSpec, 0.10f)
        val paramsAfterB = VisualParams.writeSlider(state.params, bottomSpec, 0.10f)
        state = state.onWearableEdited(WearableType.SHIRT, editedB, paramsAfterB, shirtLayerB)
        val editedBottomByte = state.params[bottomSpec.paramIndex]
        assertNotEquals(baselineSleeveByte, editedSleeveByte)
        assertNotEquals(baselineBottomByte, editedBottomByte)

        // Include a dirty sibling key that has no draftWearables entry; discard must skip it safely.
        state = state.copy(dirtySlots = state.dirtySlots + (WearableType.SHIRT to missingDraftLayer))

        // Discard layer B: layer B's parameter reverts to its saved/baseline value, while layer A's preview value survives.
        val afterDiscardB = state.onWearableDiscarded(WearableType.SHIRT, shirtLayerB)
        assertFalse(afterDiscardB.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertTrue(afterDiscardB.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertEquals(
            "Discarding layer B must keep dirty sibling layer A's visual param in params",
            editedSleeveByte,
            afterDiscardB.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            "Discarding layer B must restore layer B's visual param to its saved value",
            baselineBottomByte,
            afterDiscardB.params[bottomSpec.paramIndex],
        )
    }

    @Test
    fun multiLayerSaveKeepsBaselineFreeOfDirtySiblingVisualParams() {
        val shirtLayerA = UUID.fromString("22222222-3333-4444-5555-666666666651")
        val shirtLayerB = UUID.fromString("22222222-3333-4444-5555-666666666652")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]

        val baseShirtA = LLWearable.createDefault(WearableType.SHIRT, name = "Base Tee")
            .withSliderNormalized(sleeveSpec, 0.30f)
            .withSliderNormalized(bottomSpec, 0.45f)
        val baseShirtB = LLWearable.createDefault(WearableType.SHIRT, name = "Over Shirt")
            .withSliderNormalized(sleeveSpec, 0.30f)
            .withSliderNormalized(bottomSpec, 0.45f)

        val wornOrder = listOf<UUID?>(shirtLayerB, shirtLayerA)
        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SHIRT, baseShirtB, shirtLayerB, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, baseShirtA, shirtLayerA, wornOrder)
        val initialBaseline = requireNotNull(state.baselineParams)
        val baselineSleeveByte = initialBaseline[sleeveSpec.paramIndex]
        val baselineBottomByte = initialBaseline[bottomSpec.paramIndex]

        // Edit Sleeve Length on layer A and Bottom Length on layer B.
        val editedA = baseShirtA.withSliderNormalized(sleeveSpec, 0.85f)
        val paramsAfterA = VisualParams.writeSlider(state.params, sleeveSpec, 0.85f)
        state = state.onWearableEdited(WearableType.SHIRT, editedA, paramsAfterA, shirtLayerA)
        val editedSleeveByte = state.params[sleeveSpec.paramIndex]

        val editedB = baseShirtB.withSliderNormalized(bottomSpec, 0.05f)
        val paramsAfterB = VisualParams.writeSlider(state.params, bottomSpec, 0.05f)
        state = state.onWearableEdited(WearableType.SHIRT, editedB, paramsAfterB, shirtLayerB)
        val editedBottomByte = state.params[bottomSpec.paramIndex]
        assertNotEquals(baselineSleeveByte, editedSleeveByte)
        assertNotEquals(baselineBottomByte, editedBottomByte)

        // Save layer A while layer B is still dirty: baseline gets layer A's saved value, NOT layer B's unsaved edit.
        val afterSaveA = state.onWearableSaved(WearableType.SHIRT, editedA, itemId = shirtLayerA)
        val afterSaveABaseline = requireNotNull(afterSaveA.baselineParams)
        assertFalse(afterSaveA.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertTrue(afterSaveA.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertEquals(
            "Saving layer A must record layer A's saved visual param in baselineParams",
            editedSleeveByte,
            afterSaveABaseline[sleeveSpec.paramIndex],
        )
        assertEquals(
            "Saving layer A must not copy dirty sibling layer B's unsaved visual param into baselineParams",
            baselineBottomByte,
            afterSaveABaseline[bottomSpec.paramIndex],
        )

        // Saving layer A with null savedWearable while layer B is still dirty must preserve currentBaseline cleanly.
        val afterNullSaveA = state.onWearableSaved(WearableType.SHIRT, savedWearable = null, itemId = shirtLayerA)
        val afterNullSaveABaseline = requireNotNull(afterNullSaveA.baselineParams)
        assertEquals(
            "Null savedWearable with dirty sibling must keep baseline Sleeve Length clean",
            baselineSleeveByte,
            afterNullSaveABaseline[sleeveSpec.paramIndex],
        )
        assertEquals(
            "Null savedWearable with dirty sibling must keep baseline Bottom Length clean",
            baselineBottomByte,
            afterNullSaveABaseline[bottomSpec.paramIndex],
        )

        // Discarding layer B after saving layer A restores layer B to baseline while keeping layer A's saved value.
        val afterDiscardB = afterSaveA.onWearableDiscarded(WearableType.SHIRT, shirtLayerB)
        assertFalse(afterDiscardB.hasAnyDirty)
        assertEquals(baselineBottomByte, afterDiscardB.params[bottomSpec.paramIndex])
    }

    @Test
    fun singleLayerSaveWithNullWearableStillCopiesLiveSlotBytesIntoBaseline() {
        val skinItemId = UUID.fromString("22222222-3333-4444-5555-666666666661")
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, name = "Base Skin")
            .withSliderNormalized(skinSpec, 0.25f)

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.80f)
        val editedParams = VisualParams.writeSlider(state.params, skinSpec, 0.80f)
        state = state.onWearableEdited(WearableType.SKIN, editedSkin, editedParams, skinItemId)
        val editedSkinByte = state.params[skinSpec.paramIndex]

        val afterNullSave = state.onWearableSaved(WearableType.SKIN, savedWearable = null, itemId = skinItemId)
        assertFalse(afterNullSave.hasAnyDirty)
        assertEquals(
            "Single-layer save with null savedWearable must still copy live slot bytes into baselineParams",
            editedSkinByte,
            requireNotNull(afterNullSave.baselineParams)[skinSpec.paramIndex],
        )
    }

    @Test
    fun resetNeutralPreservesCleanHydratedNonShapeBytesAndHandlesShortParams() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555571")
        val skinParamIdx = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }.paramIndex
        val hairParamIdx = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }.paramIndex
        val eyesParamIdx = VisualParams.slidersFor(WearableType.EYES).first { it.paramIndex >= 0 }.paramIndex
        val neutralDefaults = VisualParams.defaultParams()

        val hydratedParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 210.toByte()
            it[VisualParams.IDX_TORSO_LENGTH] = 45.toByte()
            it[skinParamIdx] = 201.toByte()
            it[hairParamIdx] = 77.toByte()
            it[eyesParamIdx] = 188.toByte()
        }
        val cleanState = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = hydratedParams, revision = 1L),
        )
        assertFalse(cleanState.hasAnyDirty)

        // Reset Neutral with no dirty slots must reset only SHAPE bytes and preserve all non-shape bytes.
        val afterReset = cleanState.onResetNeutral()
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals(neutralDefaults[VisualParams.IDX_TORSO_LENGTH], afterReset.params[VisualParams.IDX_TORSO_LENGTH])
        assertEquals("Clean hydrated Skin byte must survive Reset Neutral", 201.toByte(), afterReset.params[skinParamIdx])
        assertEquals("Clean hydrated Hair byte must survive Reset Neutral", 77.toByte(), afterReset.params[hairParamIdx])
        assertEquals("Clean hydrated Eyes byte must survive Reset Neutral", 188.toByte(), afterReset.params[eyesParamIdx])
        assertTrue("SHAPE must be dirty when baseline shape differed from neutral", afterReset.isSlotDirty(WearableType.SHAPE))
        assertEquals(setOf(WearableType.SHAPE to null), afterReset.dirtySlots)

        // When baseline shape bytes already match neutral defaults, Reset Neutral keeps SHAPE clean while preserving non-shape bytes.
        val alreadyNeutralShapeParams = neutralDefaults.copyOf().also {
            it[skinParamIdx] = 144.toByte()
            it[hairParamIdx] = 33.toByte()
        }
        val neutralBaselineState = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = alreadyNeutralShapeParams, revision = 2L),
        )
        val afterNeutralReset = neutralBaselineState.onResetNeutral()
        assertFalse("SHAPE must remain clean when neutral bytes match baseline", afterNeutralReset.hasAnyDirty)
        assertTrue(afterNeutralReset.dirtySlots.isEmpty())
        assertEquals(144.toByte(), afterNeutralReset.params[skinParamIdx])
        assertEquals(33.toByte(), afterNeutralReset.params[hairParamIdx])

        // Short/unhydrated params arrays are padded safely before copying only SHAPE bytes.
        val shortParams = ByteArray(10) { 99.toByte() }
        val shortState = BodyShapeEditorState(params = shortParams)
        val afterShortReset = shortState.onResetNeutral()
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, afterShortReset.params.size)
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterShortReset.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun resetNeutralPreservesDirtySkinAndHairSlotsAndDraftWearables() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555572")
        val shapeItemId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111102")
        val hairItemId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val serverParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 175.toByte()
            it[skinSpec.paramIndex] = 80.toByte()
            it[hairSpec.paramIndex] = 60.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L))

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape").withSliderNormalized(heightSpec, 175f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin").withSliderNormalized(skinSpec, 80f / 255f)
        val baseHair = LLWearable.createDefault(WearableType.HAIR, "My Hair").withSliderNormalized(hairSpec, 60f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
        controller.onWearableLoaded(WearableType.HAIR, baseHair, hairItemId)

        // Edit Shape, Skin, and Hair.
        val editedShape = baseShape.withSliderNormalized(heightSpec, 0.92f)
        val _ = controller.onWearableEdited(
            WearableType.SHAPE,
            editedShape,
            VisualParams.writeSlider(controller.state.value.params, heightSpec, 0.92f),
            shapeItemId,
        )
        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.85f)
        val _ = controller.onWearableEdited(
            WearableType.SKIN,
            editedSkin,
            VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.85f),
            skinItemId,
        )
        val editedHair = baseHair.withSliderNormalized(hairSpec, 0.15f)
        val _ = controller.onWearableEdited(
            WearableType.HAIR,
            editedHair,
            VisualParams.writeSlider(controller.state.value.params, hairSpec, 0.15f),
            hairItemId,
        )

        val preReset = controller.state.value
        val editedHeightByte = preReset.params[VisualParams.IDX_HEIGHT]
        val editedSkinByte = preReset.params[skinSpec.paramIndex]
        val editedHairByte = preReset.params[hairSpec.paramIndex]

        // Reset Neutral with shapeItemId resets only SHAPE bytes and draft wearable, keeping Skin and Hair dirty and intact.
        val afterReset = controller.onResetNeutral(shapeItemId)
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals("Dirty Skin byte must survive Reset Neutral", editedSkinByte, afterReset.params[skinSpec.paramIndex])
        assertEquals("Dirty Hair byte must survive Reset Neutral", editedHairByte, afterReset.params[hairSpec.paramIndex])
        assertTrue(afterReset.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertTrue(afterReset.isSlotDirty(WearableType.SKIN, skinItemId))
        assertTrue(afterReset.isSlotDirty(WearableType.HAIR, hairItemId))
        assertEquals(editedSkin, afterReset.activeWearableFor(WearableType.SKIN, skinItemId))
        assertEquals(editedHair, afterReset.activeWearableFor(WearableType.HAIR, hairItemId))
        assertEquals(
            heightSpec.defaultNormalized,
            afterReset.activeWearableFor(WearableType.SHAPE, shapeItemId)!!.readSliderNormalized(heightSpec),
            1e-3f,
        )

        // Undo restores SHAPE bytes and draft wearable while leaving Skin and Hair untouched.
        val afterUndo = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preReset.activeWearableFor(WearableType.SHAPE, shapeItemId),
            previousParams = preReset.params,
            wasSlotDirty = true,
            itemId = shapeItemId,
        )
        assertEquals(editedHeightByte, afterUndo.params[VisualParams.IDX_HEIGHT])
        assertEquals(editedSkinByte, afterUndo.params[skinSpec.paramIndex])
        assertEquals(editedHairByte, afterUndo.params[hairSpec.paramIndex])
        assertEquals(editedShape, afterUndo.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(editedSkin, afterUndo.activeWearableFor(WearableType.SKIN, skinItemId))
        assertEquals(editedHair, afterUndo.activeWearableFor(WearableType.HAIR, hairItemId))
    }

    @Test
    fun resetNeutralPreservesMaleAvatarSexInWireParamsAndDraftWearable() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555574")
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val maleParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_MALE] = 255.toByte()
            it[VisualParams.IDX_HEIGHT] = 215.toByte()
            it[VisualParams.IDX_TORSO_LENGTH] = 40.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = maleParams, revision = 1L))
        val maleShape = LLWearable.createDefault(WearableType.SHAPE, "Male Shape")
            .withSliderNormalized(maleSpec, 1f)
            .withSliderNormalized(heightSpec, 215f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, maleShape, shapeItemId)
        assertTrue(controller.state.value.isMale)

        val afterReset = controller.onResetNeutral(shapeItemId)
        assertTrue("Male avatar must remain male after Reset Neutral", afterReset.isMale)
        assertEquals(255.toByte(), afterReset.params[VisualParams.IDX_MALE])
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals(neutralDefaults[VisualParams.IDX_TORSO_LENGTH], afterReset.params[VisualParams.IDX_TORSO_LENGTH])
        val resetWearable = requireNotNull(afterReset.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(1f, resetWearable.readSliderNormalized(maleSpec), 1e-3f)
        assertEquals(heightSpec.defaultNormalized, resetWearable.readSliderNormalized(heightSpec), 1e-3f)
        assertTrue("SHAPE must be dirty when male proportions differed from neutral", afterReset.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertEquals(1, afterReset.undoStack.size)
    }

    @Test
    fun resetNeutralPreservesFemaleAvatarSexInWireParamsAndDraftWearable() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555575")
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val femaleParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_MALE] = 0.toByte()
            it[VisualParams.IDX_HEIGHT] = 220.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = femaleParams, revision = 1L))
        val femaleShape = LLWearable.createDefault(WearableType.SHAPE, "Female Shape")
            .withSliderNormalized(maleSpec, 0f)
            .withSliderNormalized(heightSpec, 220f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, femaleShape, shapeItemId)
        assertFalse(controller.state.value.isMale)

        val afterReset = controller.onResetNeutral(shapeItemId)
        assertFalse("Female avatar must remain female after Reset Neutral", afterReset.isMale)
        assertEquals(0.toByte(), afterReset.params[VisualParams.IDX_MALE])
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        val resetWearable = requireNotNull(afterReset.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(0f, resetWearable.readSliderNormalized(maleSpec), 1e-3f)
        assertEquals(heightSpec.defaultNormalized, resetWearable.readSliderNormalized(heightSpec), 1e-3f)
        assertTrue(afterReset.isSlotDirty(WearableType.SHAPE, shapeItemId))
    }

    @Test
    fun resetNeutralKeepsCleanNeutralMaleBaselineCleanWithoutNoOpUndo() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555576")
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111103")
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val neutralMaleParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_MALE] = 255.toByte()
        }

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = neutralMaleParams, revision = 1L))
        var neutralMaleShape = LLWearable.createDefault(WearableType.SHAPE, "Neutral Male Shape")
        for (spec in VisualParams.EDITABLE_SLIDERS) {
            neutralMaleShape = neutralMaleShape.withSliderNormalized(
                spec,
                if (spec.paramIndex == VisualParams.IDX_MALE) 1f else spec.defaultNormalized,
            )
        }
        controller.onWearableLoaded(WearableType.SHAPE, neutralMaleShape, shapeItemId)

        val afterReset = controller.onResetNeutral(shapeItemId)
        assertTrue(afterReset.isMale)
        assertEquals(255.toByte(), afterReset.params[VisualParams.IDX_MALE])
        assertEquals(
            1f,
            requireNotNull(afterReset.activeWearableFor(WearableType.SHAPE, shapeItemId)).readSliderNormalized(maleSpec),
            1e-3f,
        )
        assertFalse("Already-neutral male baseline must stay clean", afterReset.hasAnyDirty)
        assertTrue(afterReset.dirtySlots.isEmpty())
        assertTrue("Already-neutral male reset must not push a no-op undo entry", afterReset.undoStack.isEmpty())
    }

    @Test
    fun resetNeutralClearsActiveMorphBlendSessionAndPreviewParams() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555577")
        val targetItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111104")
        val neutralDefaults = VisualParams.defaultParams()
        val maleParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_MALE] = 255.toByte()
            it[VisualParams.IDX_HEIGHT] = 190.toByte()
        }
        val targetParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_MALE] = 255.toByte()
            it[VisualParams.IDX_HEIGHT] = 250.toByte()
        }

        val initialState = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = maleParams, revision = 1L),
        ).copy(
            morphBlend = BodyShapeMorphBlendState(
                active = true,
                targetItemId = targetItemId,
                targetName = "Tall Male Target",
                targetParams = targetParams,
                targetIsMale = true,
                blendFactor = 0.75f,
            ),
        )
        assertTrue(initialState.morphBlend.active)
        assertNotEquals(initialState.params[VisualParams.IDX_HEIGHT], initialState.previewParams[VisualParams.IDX_HEIGHT])

        val afterReset = initialState.onResetNeutral()
        assertEquals(BodyShapeMorphBlendState(), afterReset.morphBlend)
        assertFalse(afterReset.morphBlend.active)
        assertTrue(afterReset.isMale)
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], afterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals(
            "previewParams must reflect neutral params without stale morph target blending",
            neutralDefaults[VisualParams.IDX_HEIGHT],
            afterReset.previewParams[VisualParams.IDX_HEIGHT],
        )
        assertTrue(afterReset.params.contentEquals(afterReset.previewParams))
    }

    @Test
    fun undoAfterResetNeutralPreservesConcurrentNonShapeEdits() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555573")
        val shapeItemId = UUID.fromString("bbbbbbbb-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("bbbbbbbb-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val serverParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 150.toByte()
            it[skinSpec.paramIndex] = 70.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L))

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Studio Shape").withSliderNormalized(heightSpec, 150f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Studio Skin").withSliderNormalized(skinSpec, 70f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

        // Edit Shape, capture slot snapshot (as BodyShapeStudio.handleResetNeutral does), then Reset Neutral.
        val editedShapeState = controller.onSliderChanged(heightSpec, 0.85f)
        val preResetHeightByte = editedShapeState.params[VisualParams.IDX_HEIGHT]
        val previousWearable = editedShapeState.activeWearableFor(WearableType.SHAPE, shapeItemId)
        val previousParams = editedShapeState.params.copyOf()
        val wasSlotDirty = editedShapeState.hasDirtyLayerInSlot(WearableType.SHAPE)

        val resetState = controller.onResetNeutral()
        assertEquals(neutralDefaults[VisualParams.IDX_HEIGHT], resetState.params[VisualParams.IDX_HEIGHT])
        assertEquals(70.toByte(), resetState.params[skinSpec.paramIndex])

        // Before Undo is pressed, user makes a concurrent Skin edit.
        val concurrentSkin = baseSkin.withSliderNormalized(skinSpec, 0.92f)
        val concurrentParams = VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.92f)
        val _ = controller.onWearableEdited(WearableType.SKIN, concurrentSkin, concurrentParams, skinItemId)
        val concurrentSkinByte = controller.state.value.params[skinSpec.paramIndex]

        // Undo Reset Neutral via slot-scoped restoreSlotSnapshot (without explicit itemId, resolving via activeKeyFor).
        val restored = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = previousWearable,
            previousParams = previousParams,
            wasSlotDirty = wasSlotDirty,
        )
        assertEquals("Undo must restore pre-reset Shape byte", preResetHeightByte, restored.params[VisualParams.IDX_HEIGHT])
        assertEquals("Undo must preserve concurrent Skin edit byte", concurrentSkinByte, restored.params[skinSpec.paramIndex])
        assertTrue("Undo must preserve Shape dirty flag", restored.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertTrue("Undo must preserve concurrent Skin dirty flag", restored.isSlotDirty(WearableType.SKIN, skinItemId))
        assertEquals(previousWearable, restored.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(concurrentSkin, restored.activeWearableFor(WearableType.SKIN, skinItemId))

        // Short previousParams passed to restoreSlotSnapshot is padded safely without wiping non-shape bytes.
        val restoredFromShort = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = previousWearable,
            previousParams = ByteArray(4),
            wasSlotDirty = true,
            itemId = shapeItemId,
        )
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, restoredFromShort.params.size)
        assertEquals("Short previousParams must not wipe concurrent Skin byte", concurrentSkinByte, restoredFromShort.params[skinSpec.paramIndex])
    }

    @Test
    fun undoAfterRevertPreservesConcurrentNonShapeEditsSavesAndLoadStates() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555575")
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111102")
        val hairItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }
        val neutralDefaults = VisualParams.defaultParams()

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        val serverParams = neutralDefaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 145.toByte()
            it[skinSpec.paramIndex] = 60.toByte()
            it[hairSpec.paramIndex] = 80.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L))

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Studio Shape").withSliderNormalized(heightSpec, 145f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Studio Skin").withSliderNormalized(skinSpec, 60f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
        controller.onWearableLoading(WearableType.HAIR, hairItemId)

        // Edit SHAPE, capture slot snapshot (as BodyShapeStudio.handleRevert does), then revert SHAPE.
        val editedShapeState = controller.onSliderChanged(heightSpec, 0.88f, shapeItemId)
        val preRevertHeightByte = editedShapeState.params[VisualParams.IDX_HEIGHT]
        val previousWearable = editedShapeState.activeWearableFor(WearableType.SHAPE, shapeItemId)
            ?: editedShapeState.activeWearableFor(WearableType.SHAPE)
        val previousParams = editedShapeState.params.copyOf()
        val wasSlotDirty = editedShapeState.hasDirtyLayerInSlot(WearableType.SHAPE)

        val revertedState = controller.onRevert()
        assertEquals(145.toByte(), revertedState.params[VisualParams.IDX_HEIGHT])
        assertFalse(revertedState.hasDirtyLayerInSlot(WearableType.SHAPE))

        // While the 5-second Undo snackbar is visible:
        // 1. User makes a concurrent Skin edit.
        val concurrentSkin = baseSkin.withSliderNormalized(skinSpec, 0.90f)
        val concurrentSkinParams = VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.90f)
        val _ = controller.onWearableEdited(WearableType.SKIN, concurrentSkin, concurrentSkinParams, skinItemId)
        val concurrentSkinByte = controller.state.value.params[skinSpec.paramIndex]

        // 2. Hair finishes loading, is edited, and is saved (updating load state, savedWearables, and baselineParams).
        val loadedHair = LLWearable.createDefault(WearableType.HAIR, "Studio Hair").withSliderNormalized(hairSpec, 80f / 255f)
        controller.onWearableLoaded(WearableType.HAIR, loadedHair, hairItemId)
        val savedHair = loadedHair.withSliderNormalized(hairSpec, 0.25f)
        val savedHairParams = VisualParams.writeSlider(controller.state.value.params, hairSpec, 0.25f)
        val _ = controller.onWearableEdited(WearableType.HAIR, savedHair, savedHairParams, hairItemId)
        controller.onWearableSaved(WearableType.HAIR, savedHair, hairItemId)
        val savedHairByte = controller.state.value.params[hairSpec.paramIndex]
        val expectedBaseline = controller.state.value.baselineParams?.copyOf()

        // 3. Another sync starts (syncPending becomes true).
        controller.onSyncStarted()
        assertTrue(controller.state.value.syncPending)

        // Undo Revert via slot-scoped restoreSlotSnapshot with explicit shapeItemId.
        val restored = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = previousWearable,
            previousParams = previousParams,
            wasSlotDirty = wasSlotDirty,
            itemId = shapeItemId,
        )
        assertEquals("Undo must restore pre-revert Shape byte", preRevertHeightByte, restored.params[VisualParams.IDX_HEIGHT])
        assertEquals("Undo must preserve concurrent Skin edit byte", concurrentSkinByte, restored.params[skinSpec.paramIndex])
        assertEquals("Undo must preserve saved Hair byte", savedHairByte, restored.params[hairSpec.paramIndex])
        assertTrue("Undo must restore Shape dirty flag", restored.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertTrue("Undo must preserve concurrent Skin dirty flag", restored.isSlotDirty(WearableType.SKIN, skinItemId))
        assertFalse("Undo must preserve clean saved Hair slot", restored.isSlotDirty(WearableType.HAIR, hairItemId))
        assertEquals(previousWearable, restored.activeWearableFor(WearableType.SHAPE, shapeItemId))
        assertEquals(concurrentSkin, restored.activeWearableFor(WearableType.SKIN, skinItemId))
        assertEquals(savedHair, restored.savedWearables[WearableType.HAIR to hairItemId])
        assertEquals(WearableLoadState.Loaded(savedHair), restored.wearableLoadStates[WearableType.HAIR to hairItemId])
        assertTrue("Undo must preserve updated baselineParams", restored.baselineParams.contentEquals(expectedBaseline))
        assertTrue("Undo must preserve syncPending", restored.syncPending)

        // Also verify null shapeItemId resolves active SHAPE key via activeKeyFor without clobbering other slots.
        val _ = controller.onRevert()
        controller.onSyncStarted()
        val restoredWithNullId = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = previousWearable,
            previousParams = previousParams,
            wasSlotDirty = wasSlotDirty,
            itemId = null,
        )
        assertEquals(preRevertHeightByte, restoredWithNullId.params[VisualParams.IDX_HEIGHT])
        assertEquals(concurrentSkinByte, restoredWithNullId.params[skinSpec.paramIndex])
        assertEquals(savedHairByte, restoredWithNullId.params[hairSpec.paramIndex])
        assertTrue(restoredWithNullId.isSlotDirty(WearableType.SHAPE, shapeItemId))
        assertTrue(restoredWithNullId.isSlotDirty(WearableType.SKIN, skinItemId))
        assertFalse(restoredWithNullId.isSlotDirty(WearableType.HAIR, hairItemId))
        assertEquals(WearableLoadState.Loaded(savedHair), restoredWithNullId.wearableLoadStates[WearableType.HAIR to hairItemId])
        assertTrue(restoredWithNullId.syncPending)
    }

    @Test
    fun appearanceDraftControllerCanUndoTracksActiveDragAndUndoDuringDrag() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555574")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val initialParams = VisualParams.defaultParams()
        val initialHeightByte = initialParams[VisualParams.IDX_HEIGHT]

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        assertFalse(controller.canUndo.value)
        assertFalse(controller.canRedo.value)
        assertEquals(controller.state.value.canUndo, controller.canUndo.value)
        assertEquals(controller.state.value.canRedo, controller.canRedo.value)

        // First drag tick must enable canUndo immediately and stay in sync with state.canUndo.
        val dragged = controller.onSliderChanged(heightSpec, 0.85f)
        assertTrue("canUndo flow must turn true during an active first drag", controller.canUndo.value)
        assertEquals(dragged.canUndo, controller.canUndo.value)
        assertFalse(controller.canRedo.value)
        assertEquals(dragged.canRedo, controller.canRedo.value)
        assertTrue("Active drag should not push to undoStack before release", dragged.undoStack.isEmpty())

        // Calling undo() during an active drag restores pre-drag params and updates both flows.
        val undone = controller.undo()
        assertNotNull("undo() must succeed during an active drag", undone)
        assertEquals(initialHeightByte, undone!!.params[VisualParams.IDX_HEIGHT])
        assertFalse(controller.canUndo.value)
        assertEquals(undone.canUndo, controller.canUndo.value)
        assertTrue(controller.canRedo.value)
        assertEquals(undone.canRedo, controller.canRedo.value)

        // Redoing re-applies the undone drag value and updates flows accordingly.
        val redone = controller.redo()
        assertNotNull(redone)
        assertEquals(dragged.params[VisualParams.IDX_HEIGHT], redone!!.params[VisualParams.IDX_HEIGHT])
        assertTrue(controller.canUndo.value)
        assertEquals(redone.canUndo, controller.canUndo.value)
        assertFalse(controller.canRedo.value)
        assertEquals(redone.canRedo, controller.canRedo.value)
    }

    @Test
    fun appearanceDraftControllerCanUndoClearsOnNoOpDragAndStaysFalseWhenUnhydrated() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555575")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val initialParams = VisualParams.defaultParams()
        val startNormalized = VisualParams.readSlider(initialParams, heightSpec)

        // Unhydrated controller must keep canUndo/canRedo false even when a slider drag sets dragStartSnapshot.
        val unhydratedController = AppearanceDraftController(setSessionEditingDirty = {})
        val unhydratedDragged = unhydratedController.onSliderChanged(heightSpec, 0.9f)
        assertNotNull(unhydratedDragged.dragStartSnapshot)
        assertFalse("Unhydrated state must keep canUndo false during drag", unhydratedController.canUndo.value)
        assertEquals(unhydratedDragged.canUndo, unhydratedController.canUndo.value)
        assertFalse(unhydratedController.canRedo.value)
        assertEquals(unhydratedDragged.canRedo, unhydratedController.canRedo.value)

        // Hydrated no-op drag: drag away, return to starting value, then release -> canUndo returns to false.
        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        val _ = controller.onSliderChanged(heightSpec, 0.9f)
        assertTrue(controller.canUndo.value)
        assertEquals(controller.state.value.canUndo, controller.canUndo.value)

        val _ = controller.onSliderChanged(heightSpec, startNormalized)
        assertTrue("canUndo remains true while dragStartSnapshot is active", controller.canUndo.value)

        controller.onSliderDragFinished()
        assertNull(controller.state.value.dragStartSnapshot)
        assertTrue("No-op drag must not push an undo step", controller.state.value.undoStack.isEmpty())
        assertFalse("canUndo must return to false after a no-op drag finishes", controller.canUndo.value)
        assertEquals(controller.state.value.canUndo, controller.canUndo.value)
        assertFalse(controller.canRedo.value)
        assertEquals(controller.state.value.canRedo, controller.canRedo.value)
    }

    @Test
    fun savingNoModifyWearableAsCopyPromotesPermissionsAndEnablesInPlaceSaveOnNextEdit() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555581")
        val originalItemId = UUID.fromString("22222222-2222-3333-4444-555555555581")
        val copiedItemId = UUID.fromString("33333333-2222-3333-4444-555555555581")
        val creatorId = UUID.fromString("44444444-2222-3333-4444-555555555581")
        val jacketSlider = VisualParams.slidersFor(WearableType.JACKET).first()

        val readOnlyJacket =
            LLWearable(
                name = "Locked Jacket",
                typeCode = WearableType.JACKET.code,
                permissions = WearablePermissions(
                    baseMask = WearablePermissions.PERM_COPY or WearablePermissions.PERM_TRANSFER,
                    ownerMask = WearablePermissions.PERM_COPY,
                    creatorId = creatorId,
                    ownerId = avatarId,
                ),
                saleInfo = WearableSaleInfo(saleType = "copy", salePrice = 99),
            )
        assertFalse(readOnlyJacket.permissions.isModifiable)

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        controller.onWearableLoaded(WearableType.JACKET, readOnlyJacket, originalItemId)

        // User edits a slider on the read-only jacket; in-place save must be blocked.
        val editedJacket = readOnlyJacket.withSliderNormalized(jacketSlider, 0.8f)
        val editedParams = VisualParams.writeSlider(controller.state.value.params, jacketSlider, 0.8f)
        val _ = controller.onWearableEdited(WearableType.JACKET, editedJacket, editedParams, originalItemId)
        val beforeSave = controller.state.value
        val activeBeforeSave = beforeSave.activeWearableFor(WearableType.JACKET, originalItemId)!!
        assertFalse(activeBeforeSave.permissions.isModifiable)
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = beforeSave.loadStateFor(WearableType.JACKET, originalItemId),
                isSlotDirty = beforeSave.isSlotDirty(WearableType.JACKET, originalItemId),
                canModify = activeBeforeSave.permissions.isModifiable,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )

        // Save as Copy promotes permissions, resets saleInfo, updates name, and moves cache entries to copiedItemId.
        val savedCopy = activeBeforeSave.asOwnedEditableCopy(newName = "Locked Jacket (Copy)", ownerId = avatarId)
        controller.onWearableSaved(
            slot = WearableType.JACKET,
            savedWearable = savedCopy,
            itemId = originalItemId,
            newItemId = copiedItemId,
        )

        val afterSave = controller.state.value
        val key = WearableType.JACKET to copiedItemId
        val loadedAfter = (afterSave.wearableLoadStates[key] as WearableLoadState.Loaded).wearable
        val savedAfter = afterSave.savedWearables[key]!!
        val draftAfter = afterSave.draftWearables[key]!!
        for (wearable in listOf(loadedAfter, savedAfter, draftAfter)) {
            assertTrue(wearable.permissions.isModifiable)
            assertEquals("Locked Jacket (Copy)", wearable.name)
            assertEquals(avatarId, wearable.permissions.ownerId)
            assertEquals(WearableSaleInfo(), wearable.saleInfo)
        }
        assertFalse(afterSave.isSlotDirty(WearableType.JACKET, copiedItemId))

        // On the next edit to the new copy, Read-Only is cleared and in-place Save is enabled.
        val nextEdited = draftAfter.withSliderNormalized(jacketSlider, 0.4f)
        val nextParams = VisualParams.writeSlider(afterSave.params, jacketSlider, 0.4f)
        val _ = controller.onWearableEdited(WearableType.JACKET, nextEdited, nextParams, copiedItemId)
        val afterNextEdit = controller.state.value
        val activeAfterNextEdit = afterNextEdit.activeWearableFor(WearableType.JACKET, copiedItemId)!!
        assertTrue(activeAfterNextEdit.permissions.isModifiable)
        assertTrue(
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = afterNextEdit.loadStateFor(WearableType.JACKET, copiedItemId),
                isSlotDirty = afterNextEdit.isSlotDirty(WearableType.JACKET, copiedItemId),
                canModify = activeAfterNextEdit.permissions.isModifiable,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )
    }

    @Test
    fun savingNoModifyShapeAsNewViaSyncStatePromotesPermissionsEvenWhenPreviousItemIdWasNull() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555582")
        val oldShapeId = UUID.fromString("22222222-2222-3333-4444-555555555582")
        val newShapeId = UUID.fromString("33333333-2222-3333-4444-555555555582")
        val creatorId = UUID.fromString("44444444-2222-3333-4444-555555555582")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }

        val readOnlyShape =
            LLWearable(
                name = "Starter Shape",
                typeCode = WearableType.SHAPE.code,
                permissions = WearablePermissions(
                    baseMask = WearablePermissions.PERM_COPY,
                    ownerMask = WearablePermissions.PERM_COPY,
                    creatorId = creatorId,
                    ownerId = avatarId,
                ),
                saleInfo = WearableSaleInfo(saleType = "original", salePrice = 50),
            )

        // Case 1: previous shape key had a non-null itemId and sync transitions to newShapeId.
        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHAPE, readOnlyShape, oldShapeId)
        val _ = controller.onSliderCommitted(heightSpec, 0.75f, oldShapeId)
        controller.onSyncStarted(saveAsNew = true)
        controller.onSyncStateChanged(
            syncState = AppearanceSyncState.Succeeded(),
            shapeItemId = newShapeId,
            shapeName = "Starter Shape (Edited)",
            ownerId = avatarId,
        )

        val syncedState = controller.state.value
        val newKey = WearableType.SHAPE to newShapeId
        assertFalse(syncedState.dirty)
        assertFalse(syncedState.syncSaveAsNewPending)
        for (wearable in listOf(
            (syncedState.wearableLoadStates[newKey] as WearableLoadState.Loaded).wearable,
            syncedState.savedWearables[newKey]!!,
            syncedState.draftWearables[newKey]!!,
        )) {
            assertTrue(wearable.permissions.isModifiable)
            assertEquals("Starter Shape (Edited)", wearable.name)
            assertEquals(avatarId, wearable.permissions.ownerId)
            assertEquals(WearableSaleInfo(), wearable.saleInfo)
        }

        val _ = controller.onSliderCommitted(heightSpec, 0.60f, newShapeId)
        val reEdited = controller.state.value
        assertTrue(
            BodyShapeEditorLogic.canSaveWearableInPlace(
                loadState = reEdited.loadStateFor(WearableType.SHAPE, newShapeId),
                isSlotDirty = reEdited.isSlotDirty(WearableType.SHAPE, newShapeId),
                canModify = reEdited.activeWearableFor(WearableType.SHAPE, newShapeId)?.permissions?.isModifiable == true,
                hasRequiredCap = true,
                saving = false,
                syncActive = false,
            ),
        )

        // Case 2: previous shape key had a null itemId before first save-as-new sync.
        val nullIdController = AppearanceDraftController(setSessionEditingDirty = {})
        nullIdController.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        nullIdController.onWearableLoaded(WearableType.SHAPE, readOnlyShape, itemId = null)
        val _ = nullIdController.onSliderCommitted(heightSpec, 0.7f, itemId = null)
        nullIdController.onSyncStarted(saveAsNew = true)
        nullIdController.onSyncStateChanged(
            syncState = AppearanceSyncState.Succeeded(),
            shapeItemId = newShapeId,
            shapeName = "Starter Shape (Edited)",
            ownerId = avatarId,
        )

        val promoted = nullIdController.state.value.activeWearableFor(WearableType.SHAPE, newShapeId)!!
        assertTrue(promoted.permissions.isModifiable)
        assertEquals("Starter Shape (Edited)", promoted.name)
        assertEquals(WearableSaleInfo(), promoted.saleInfo)
    }

    @Test
    fun inPlaceShapeSyncPreservesExistingPermissionsSaleInfoAndName() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555583")
        val shapeId = UUID.fromString("22222222-2222-3333-4444-555555555583")
        val creatorId = UUID.fromString("44444444-2222-3333-4444-555555555583")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }

        val customPerms = WearablePermissions(
            baseMask = WearablePermissions.PERM_ALL,
            ownerMask = WearablePermissions.PERM_MODIFY or WearablePermissions.PERM_COPY,
            groupMask = WearablePermissions.PERM_TRANSFER,
            everyoneMask = 0L,
            nextOwnerMask = WearablePermissions.PERM_TRANSFER,
            creatorId = creatorId,
            ownerId = avatarId,
            lastOwnerId = creatorId,
        )
        val customSaleInfo = WearableSaleInfo(saleType = "copy", salePrice = 75)
        val editableShape =
            LLWearable(
                name = "Original Shape Name",
                typeCode = WearableType.SHAPE.code,
                permissions = customPerms,
                saleInfo = customSaleInfo,
            )

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHAPE, editableShape, shapeId)
        val _ = controller.onSliderCommitted(heightSpec, 0.65f, shapeId)
        controller.onSyncStarted(saveAsNew = false)
        controller.onSyncStateChanged(
            syncState = AppearanceSyncState.Succeeded(),
            shapeItemId = shapeId,
            shapeName = "Ignored Different Name",
            ownerId = avatarId,
            savedAsNew = false,
        )

        val afterInPlace = controller.state.value
        val activeAfter = afterInPlace.activeWearableFor(WearableType.SHAPE, shapeId)!!
        assertEquals("Original Shape Name", activeAfter.name)
        assertEquals(customPerms, activeAfter.permissions)
        assertEquals(customSaleInfo, activeAfter.saleInfo)
    }

    @Test
    fun bodyShapeStudioSheetClosesImmediatelyWhenOnlyNonShapeSlotsAreDirty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        val nonShapeCases = listOf(
            Triple(WearableType.SKIN, skinSpec, UUID.fromString("cccccccc-1111-4111-8111-111111111101")),
            Triple(WearableType.HAIR, hairSpec, UUID.fromString("cccccccc-1111-4111-8111-111111111102")),
            Triple(WearableType.SHIRT, shirtSpec, UUID.fromString("cccccccc-1111-4111-8111-111111111103")),
        )

        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )

        var closeCount = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioSheet(
                    host = host,
                    onClose = { closeCount += 1 },
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        for ((index, triple) in nonShapeCases.withIndex()) {
            val (slot, spec, itemId) = triple
            val baseline = VisualParams.defaultParams().also {
                it[spec.paramIndex] = 80.toByte()
            }
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = (index + 2).toLong(),
                ),
            )
            val baseWearable = LLWearable.createDefault(slot, "Base ${slot.name}")
                .withSliderNormalized(spec, 80f / 255f)
            host.appearanceDraft.onWearableLoaded(slot, baseWearable, itemId)
            val editedWearable = baseWearable.withSliderNormalized(spec, 0.85f)
            val editedParams = VisualParams.writeSlider(host.appearanceDraft.state.value.params, spec, 0.85f)
            val _ = host.appearanceDraft.onWearableEdited(slot, editedWearable, editedParams, itemId)
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()

            assertTrue("Expected $slot to be dirty", host.appearanceDraft.state.value.isSlotDirty(slot, itemId))
            assertFalse("Expected SHAPE to remain clean", host.appearanceDraft.state.value.hasDirtyLayerInSlot(WearableType.SHAPE))

            val beforeCloseCount = closeCount
            val _ = composeRule.onNodeWithTag("shape_sheet_close").performClick()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()

            assertEquals("Closing sheet with only $slot dirty must close immediately", beforeCloseCount + 1, closeCount)
            composeRule.onNodeWithTag("shape_sheet_discard_confirm").assertDoesNotExist()
            assertTrue("$slot dirty flag must remain intact after closing sheet", host.appearanceDraft.state.value.isSlotDirty(slot, itemId))
            assertEquals(editedWearable, host.appearanceDraft.state.value.activeWearableFor(slot, itemId))
            assertEquals(editedParams[spec.paramIndex], host.appearanceDraft.state.value.previewParams[spec.paramIndex])
        }
    }

    @Test
    fun bodyShapeStudioSheetDiscardConfirmRevertsOnlyShapeAndPreservesDirtySkin() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val baseline = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 110.toByte()
            it[skinSpec.paramIndex] = 75.toByte()
        }
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId ?: UUID.randomUUID(),
                visualParams = baseline,
                revision = 1L,
            ),
        )

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Baseline Shape")
            .withSliderNormalized(heightSpec, 110f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Baseline Skin")
            .withSliderNormalized(skinSpec, 75f / 255f)
        host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.88f)
        val skinEditedParams = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 0.88f)
        val _ = host.appearanceDraft.onWearableEdited(WearableType.SKIN, editedSkin, skinEditedParams, skinItemId)
        val editedSkinByte = host.appearanceDraft.state.value.params[skinSpec.paramIndex]

        val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.90f)
        assertTrue(host.appearanceDraft.state.value.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertTrue(host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId))
        assertNotEquals(110.toByte(), host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])

        var closed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioSheet(
                    host = host,
                    onClose = { closed = true },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_sheet_close").performClick()
        composeRule.waitForIdle()

        assertFalse("Closing with dirty SHAPE must prompt before closing", closed)
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_sheet_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertTrue("Confirming discard must invoke onClose", closed)
        val after = host.appearanceDraft.state.value
        assertFalse("SHAPE must be clean after discard confirm", after.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertEquals("SHAPE height must revert to baseline", 110.toByte(), after.previewParams[VisualParams.IDX_HEIGHT])
        assertEquals(baseShape, after.activeWearableFor(WearableType.SHAPE, shapeItemId))

        assertTrue("SKIN dirty flag must be preserved after shape discard", after.isSlotDirty(WearableType.SKIN, skinItemId))
        assertTrue("hasAnyDirty must stay true while SKIN is still dirty", after.hasAnyDirty)
        assertEquals("SKIN draft wearable must be preserved", editedSkin, after.activeWearableFor(WearableType.SKIN, skinItemId))
        assertEquals("SKIN preview param byte must be preserved", editedSkinByte, after.previewParams[skinSpec.paramIndex])
    }

    @Test
    fun appearanceDraftControllerOnRevertPreservesSessionDirtySkinSlot() {
        val avatarId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val shapeItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111102")
        val skinItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        var reportedSlots: Set<WearableType> = emptySet()
        val controller = AppearanceDraftController(
            setSessionEditingDirty = {},
            setSessionDirtySlots = { reportedSlots = it },
            getSessionDirtySlots = { reportedSlots },
        )
        val baseline = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 120.toByte()
            it[skinSpec.paramIndex] = 64.toByte()
        }
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = baseline, revision = 1L))
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Ctrl Shape").withSliderNormalized(heightSpec, 120f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Ctrl Skin").withSliderNormalized(skinSpec, 64f / 255f)
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.80f)
        val editedParams = VisualParams.writeSlider(controller.state.value.params, skinSpec, 0.80f)
        val _ = controller.onWearableEdited(WearableType.SKIN, editedSkin, editedParams, skinItemId)
        val editedSkinByte = controller.state.value.params[skinSpec.paramIndex]
        val _ = controller.onSliderCommitted(heightSpec, 0.85f)
        assertEquals(setOf(WearableType.SHAPE, WearableType.SKIN), reportedSlots)

        val reverted = controller.onRevert()
        assertEquals(setOf(WearableType.SKIN), reportedSlots)
        assertFalse(reverted.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertTrue(reverted.isSlotDirty(WearableType.SKIN, skinItemId))
        assertEquals(120.toByte(), reverted.previewParams[VisualParams.IDX_HEIGHT])
        assertEquals(editedSkinByte, reverted.previewParams[skinSpec.paramIndex])
        assertEquals(editedSkin, reverted.activeWearableFor(WearableType.SKIN, skinItemId))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionStateFlow(session: ViewerSession, fieldName: String, value: T) {
        if (fieldName == "_wornWearables") {
            val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply { isAccessible = true }
            val store = storeField.get(session)
            val field = store.javaClass.getDeclaredField("_wornWearables").apply { isAccessible = true }
            val flow = field.get(store) as MutableStateFlow<T>
            flow.value = value
            return
        }
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun composeSlotAndLayerChipsDisableDuringActiveSyncAndReEnableWhenIdle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111102")
        val shirtLayer0Id = UUID.fromString("cccccccc-1111-4111-8111-111111111103")
        val shirtLayer1Id = UUID.fromString("cccccccc-1111-4111-8111-111111111104")
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "Test Shape")),
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Test Skin")),
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Base Tee"),
                WornWearable(WearableType.SHIRT, shirtLayer1Id, UUID.randomUUID(), "Over Shirt"),
            ),
        )

        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, LLWearable.createDefault(WearableType.SHAPE, "Test Shape"), shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, LLWearable.createDefault(WearableType.SKIN, "Test Skin"), skinItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, LLWearable.createDefault(WearableType.SHIRT, "Base Tee"), shirtLayer0Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, LLWearable.createDefault(WearableType.SHIRT, "Over Shirt"), shirtLayer1Id)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            // Switch to stacked SHIRT slot so both slot chips and layer chips are visible.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").assertIsEnabled()

            // Active Uploading sync disables both horizontal slot chips and stacked layer chips.
            // Disable autoAdvance while the indeterminate sync spinner is visible so waitForIdle does not spin.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingWearable(WearableType.SKIN)))
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").assertIsNotEnabled()

            // Active Baking sync keeps them disabled.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Baking(AppearanceBakeStage.BAKING_APPEARANCE))
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsNotEnabled()

            // Returning to Idle re-enables both horizontal slot chips and stacked layer chips.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeInPlaceSaveCapturesOriginatingSlotAndDisablesChipsDuringMidSaveSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "My Skin")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            val baseline = VisualParams.defaultParams().also {
                it[VisualParams.IDX_HEIGHT] = 100.toByte()
                it[skinSpec.paramIndex] = 80.toByte()
            }
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = 1L,
                ),
            )
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
                .withSliderNormalized(heightSpec, 100f / 255f)
            val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
                .withSliderNormalized(skinSpec, 80f / 255f)
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

            // Dirty SHAPE with undo history, and dirty SKIN.
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.80f, itemId = shapeItemId)
            val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.90f)
            val paramsWithSkinEdit = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 0.90f)
            val _ = host.appearanceDraft.onWearableEdited(WearableType.SKIN, editedSkin, paramsWithSkinEdit, skinItemId)
            val expectedSavedSkinByte = host.appearanceDraft.state.value.params[skinSpec.paramIndex]
            assertTrue("SHAPE must have undo history before save", host.appearanceDraft.state.value.canUndo)

            var focusShapeSlotNonce by mutableIntStateOf(0)
            val saveGate = CompletableDeferred<UUID>()
            var recordedSlot: WearableType? = null
            var recordedWearable: LLWearable? = null
            var recordedItemId: UUID? = null
            var recordedParams: ByteArray? = ByteArray(1)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        focusShapeSlotNonce = focusShapeSlotNonce,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        saveWearableInPlaceAction = { slot, wearable, visualParams, itemId ->
                            recordedSlot = slot
                            recordedWearable = wearable
                            recordedItemId = itemId
                            recordedParams = visualParams
                            saveGate.await()
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Switch to SKIN and start an in-place save.
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            // While save is suspended, slot chips must be disabled.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsNotEnabled()

            // Force an external mid-save slot switch back to SHAPE via focusShapeSlotNonce.
            focusShapeSlotNonce = 1
            composeRule.waitForIdle()

            // Complete the suspended SKIN save after selectedSlot has already changed to SHAPE.
            val _ = saveGate.complete(UUID.randomUUID())
            composeRule.waitForIdle()

            assertEquals(WearableType.SKIN, recordedSlot)
            assertEquals(skinItemId, recordedItemId)
            assertNull("AppearanceEditorTab must not pass combined editorState.params on save", recordedParams)
            assertEquals(
                expectedSavedSkinByte,
                recordedWearable?.applyToVisualParams(baseline)?.get(skinSpec.paramIndex),
            )

            val afterSave = host.appearanceDraft.state.value
            assertFalse("Originating SKIN slot must be cleared from dirtySlots", afterSave.isSlotDirty(WearableType.SKIN, skinItemId))
            assertEquals("My Skin", afterSave.activeWearableFor(WearableType.SKIN, skinItemId)?.name)
            assertTrue("SHAPE slot must remain dirty", afterSave.isSlotDirty(WearableType.SHAPE, shapeItemId))
            assertEquals("SHAPE draft must not be overwritten by SKIN", "My Shape", afterSave.activeWearableFor(WearableType.SHAPE, shapeItemId)?.name)
            assertTrue("SHAPE undo history must be preserved when SKIN finishes saving", afterSave.canUndo)

            // Chips re-enable after save completes.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").assertIsEnabled()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeSaveAsCopyCapturesOriginatingSlotAndLayerDuringMidSaveSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val shirtLayer0Id = UUID.fromString("eeeeeeee-1111-4111-8111-111111111102")
        val shirtLayer1Id = UUID.fromString("eeeeeeee-1111-4111-8111-111111111103")
        val copiedShirtId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111104")
        val shirtTexId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111105")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Base Tee"),
                WornWearable(WearableType.SHIRT, shirtLayer1Id, UUID.randomUUID(), "Over Shirt"),
            ),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 110.toByte() }
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = 1L,
                ),
            )
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
                .withSliderNormalized(heightSpec, 110f / 255f)
            val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Base Tee")
            val baseShirt1 = LLWearable.createDefault(WearableType.SHIRT, "Over Shirt")
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt1, shirtLayer1Id)

            // Dirty SHAPE with undo history, plus dirty SHIRT layers 0 and 1.
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.78f, itemId = shapeItemId)
            val editedShirt0 = baseShirt0.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
            val editedShirt1 = baseShirt1.withTexture(AvatarTextureSlots.UPPER_SHIRT, UUID.fromString("eeeeeeee-1111-4111-8111-111111111106"))
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt0,
                host.appearanceDraft.state.value.params,
                shirtLayer0Id,
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt1,
                host.appearanceDraft.state.value.params,
                shirtLayer1Id,
            )
            assertTrue("SHAPE must have undo history before copy", host.appearanceDraft.state.value.canUndo)

            var focusShapeSlotNonce by mutableIntStateOf(0)
            val copyGate = CompletableDeferred<WornWearable>()
            var recordedSlot: WearableType? = null
            var recordedItemId: UUID? = null

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        focusShapeSlotNonce = focusShapeSlotNonce,
                        saveWearableAsCopyAction = { slot, _, _, _, itemId ->
                            recordedSlot = slot
                            recordedItemId = itemId
                            copyGate.await()
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Switch to SHIRT, select layer 0, open Save As Copy dialog, and confirm.
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            // While save-as-copy is suspended, both slot chips and stacked layer chips must be disabled.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").assertIsNotEnabled()

            // Force an external mid-save slot switch to SHAPE via focusShapeSlotNonce.
            focusShapeSlotNonce = 1
            composeRule.waitForIdle()

            // Complete the suspended SHIRT copy after selectedSlot has changed to SHAPE.
            val _ = copyGate.complete(
                WornWearable(
                    wearableType = WearableType.SHIRT,
                    itemId = copiedShirtId,
                    assetId = UUID.randomUUID(),
                    name = "Base Tee (Copy)",
                ),
            )
            composeRule.waitForIdle()

            assertEquals(WearableType.SHIRT, recordedSlot)
            assertEquals(shirtLayer0Id, recordedItemId)

            val afterCopy = host.appearanceDraft.state.value
            assertFalse("Original SHIRT layer 0 must be cleared from dirtySlots", afterCopy.isSlotDirty(WearableType.SHIRT, shirtLayer0Id))
            assertFalse("Copied SHIRT layer must be clean", afterCopy.isSlotDirty(WearableType.SHIRT, copiedShirtId))
            assertEquals("Base Tee (Copy)", afterCopy.activeWearableFor(WearableType.SHIRT, copiedShirtId)?.name)
            assertEquals("Sibling SHIRT layer 1 must remain intact", "Over Shirt", afterCopy.activeWearableFor(WearableType.SHIRT, shirtLayer1Id)?.name)
            assertTrue("SHAPE slot must remain dirty", afterCopy.isSlotDirty(WearableType.SHAPE, shapeItemId))
            assertEquals("SHAPE draft must not be overwritten by SHIRT copy", "My Shape", afterCopy.activeWearableFor(WearableType.SHAPE, shapeItemId)?.name)
            assertTrue("SHAPE undo history must be preserved when SHIRT copy completes", afterCopy.canUndo)

            // Chips re-enable after save-as-copy completes.
            val _ = composeRule.onNodeWithTag("appearance_slot_shape").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").assertIsEnabled()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeSaveAsCopyReconcilesDraftAndSelectionEvenWhenBakeFails() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("ffffffff-1111-4111-8111-111111111101")
        val shirtLayer0Id = UUID.fromString("ffffffff-1111-4111-8111-111111111102")
        val shirtLayer1Id = UUID.fromString("ffffffff-1111-4111-8111-111111111103")
        val copiedShirtId = UUID.fromString("ffffffff-1111-4111-8111-111111111104")
        val shirtTexId = UUID.fromString("ffffffff-1111-4111-8111-111111111105")
        val copiedWorn = WornWearable(
            wearableType = WearableType.SHIRT,
            itemId = copiedShirtId,
            assetId = UUID.randomUUID(),
            name = "Base Tee (Copy)",
        )
        val initialWornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Base Tee"),
                WornWearable(WearableType.SHIRT, shirtLayer1Id, UUID.randomUUID(), "Over Shirt"),
            ),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", initialWornMap)
            // Seed a stale Failed state beforehand to verify clearAppearanceSyncStatus runs before save.
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Failed(AppearanceSyncFailureReason.ShapeSyncFailed("Stale sync failure")),
            )

            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Base Tee")
            val baseShirt1 = LLWearable.createDefault(WearableType.SHIRT, "Over Shirt")
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt1, shirtLayer1Id)
            val editedShirt0 = baseShirt0.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
            val editedShirt1 = baseShirt1.withTexture(
                AvatarTextureSlots.UPPER_SHIRT,
                UUID.fromString("ffffffff-1111-4111-8111-111111111106"),
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt0,
                host.appearanceDraft.state.value.params,
                shirtLayer0Id,
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt1,
                host.appearanceDraft.state.value.params,
                shirtLayer1Id,
            )

            var syncStateBeforeCopyAction: AppearanceSyncState? = null
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        saveWearableAsCopyAction = { _, _, _, _, _ ->
                            syncStateBeforeCopyAction = host.session.appearanceSyncState.value
                            // Mirror ViewerSession.saveWearableAsCopy: fail SSA bake while still returning newWorn.
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(AppearanceSyncFailureReason.GridBakeRequestFailed("Bake timed out"), retryable = true),
                            )
                            copiedWorn
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Stale sync status must be cleared before saveWearableAsCopyAction runs",
                AppearanceSyncState.Idle,
                syncStateBeforeCopyAction,
            )

            val afterCopy = host.appearanceDraft.state.value
            assertFalse("Replaced item dirty flag must be cleared on bake failure", afterCopy.isSlotDirty(WearableType.SHIRT, shirtLayer0Id))
            assertFalse("Newly worn copy must be clean after save", afterCopy.isSlotDirty(WearableType.SHIRT, copiedShirtId))
            assertEquals("Base Tee (Copy)", afterCopy.activeWearableFor(WearableType.SHIRT, copiedShirtId)?.name)
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText("Bake timed out", substring = true)[0].assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeCopySaveCapOverflowShowsErrorWithoutSelectingUnwornCopy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shapeItemId = UUID.fromString("ffffffff-1111-4111-8111-111111111201")
        val shirtLayer0Id = UUID.fromString("ffffffff-1111-4111-8111-111111111202")
        val shirtTexId = UUID.fromString("ffffffff-1111-4111-8111-111111111204")
        val initialWornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Base Tee")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", initialWornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Base Tee")
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id)
            val editedShirt0 = baseShirt0.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt0,
                host.appearanceDraft.state.value.params,
                shirtLayer0Id,
            )

            var copySaveCalls = 0
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        saveWearableAsCopyAction = { _, _, _, _, _ ->
                            copySaveCalls += 1
                            // Mirror ViewerSession.saveWearableAsCopyImpl on CopyWearableCommitOutcome.MaxWearablesExceeded.
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                                        isCopy = true,
                                        detail = "Maximum 60 worn wearables reached",
                                    ),
                                    retryable = false,
                                    persisted = true,
                                ),
                            )
                            throw IllegalStateException("Maximum 60 worn wearables reached")
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            val afterCopy = host.appearanceDraft.state.value
            assertEquals(
                "Cap overflow must keep the original worn SHIRT layer active",
                "Base Tee",
                afterCopy.activeWearableFor(WearableType.SHIRT, shirtLayer0Id)?.name,
            )
            assertTrue(
                "Original SHIRT layer must remain dirty when unworn copy is not selected",
                afterCopy.isSlotDirty(WearableType.SHIRT, shirtLayer0Id),
            )
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Retry must not upload a duplicate copy when persisted = true",
                1,
                copySaveCalls,
            )
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }
}

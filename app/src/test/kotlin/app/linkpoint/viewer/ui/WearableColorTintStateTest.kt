package app.linkpoint.viewer.ui

import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WearableColorTintStateTest {
    @Test
    fun wireBackedTintUpdatesAllThreeRgbParamsAndWireBytesAtomically() {
        val jacketId = UUID.fromString("11111111-0001-4001-8001-000000000001")
        val initial = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = UUID.randomUUID(),
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )
        val savedJacket = LLWearable.createDefault(WearableType.JACKET, "Denim Jacket")
        val loaded = initial.onWearableLoaded(WearableType.JACKET, savedJacket, jacketId, listOf(jacketId))

        val tinted = loaded.onWearableTintChanged(WearableType.JACKET, 0.2f, 0.5f, 0.8f, jacketId)
        val draft = tinted.activeWearableFor(WearableType.JACKET, jacketId)!!
        assertEquals(0.2f, draft.parameters[834]!!, 1e-4f)
        assertEquals(0.5f, draft.parameters[835]!!, 1e-4f)
        assertEquals(0.8f, draft.parameters[836]!!, 1e-4f)
        assertTrue(tinted.isSlotDirty(WearableType.JACKET, jacketId))

        val spec = VisualParams.tintSpecFor(WearableType.JACKET)!!
        assertEquals(51, tinted.params[spec.redWireIndex].toInt() and 0xFF)
        assertEquals(128, tinted.params[spec.greenWireIndex].toInt() and 0xFF)
        assertEquals(204, tinted.params[spec.blueWireIndex].toInt() and 0xFF)
    }

    @Test
    fun wearableOnlyTattooAndUniversalPersistWithoutModifyingWireParams() {
        val baseWire = VisualParams.defaultParams()
        for ((slot, ids) in listOf(
            WearableType.TATTOO to Triple(1071, 1072, 1073),
            WearableType.UNIVERSAL to Triple(1200, 1201, 1202),
        )) {
            val itemId = UUID.randomUUID()
            val loaded = BodyShapeEditorState.initial(
                AvatarAppearanceState(
                    avatarId = UUID.randomUUID(),
                    visualParams = baseWire,
                    revision = 1L,
                ),
            ).onWearableLoaded(slot, LLWearable.createDefault(slot, "Layer ${slot.label}"), itemId, listOf(itemId))

            val edited = loaded.onWearableTintChanged(slot, 0.25f, 0.6f, 0.9f, itemId)
            assertTrue(edited.isSlotDirty(slot, itemId))
            assertEquals(VisualParams.STANDARD_PARAM_COUNT, edited.params.size)
            assertTrue("$slot must not modify 249-byte wire params", edited.params.contentEquals(baseWire))

            val draft = edited.activeWearableFor(slot, itemId)!!
            assertEquals(0.25f, draft.parameters[ids.first]!!, 1e-4f)
            assertEquals(0.6f, draft.parameters[ids.second]!!, 1e-4f)
            assertEquals(0.9f, draft.parameters[ids.third]!!, 1e-4f)

            // Simulate save & reload round-trip.
            val reloaded = LLWearable.parse(draft.serialize())
            val savedState = edited.onWearableSaved(slot, reloaded, itemId, itemId)
            assertFalse(savedState.isSlotDirty(slot, itemId))
            val (r, g, b) = AvatarLayerCompositor.extractWearableTint(
                slot,
                savedState.activeWearableFor(slot, itemId)!!.parameters,
            )
            assertEquals(0.25f, r, 1e-4f)
            assertEquals(0.6f, g, 1e-4f)
            assertEquals(0.9f, b, 1e-4f)
        }
    }

    @Test
    fun resetRestoresSavedBaselineFirstThenDefaultWhiteAndSupportsUndoRestore() {
        val shirtId = UUID.fromString("22222222-0001-4001-8001-000000000001")
        val savedShirt = LLWearable.createDefault(WearableType.SHIRT, "Navy Tee")
            .withTint(0.1f, 0.2f, 0.4f)
        val loaded = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = UUID.randomUUID(),
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        ).onWearableLoaded(WearableType.SHIRT, savedShirt, shirtId, listOf(shirtId))

        // Edit to crimson.
        val edited = loaded.onWearableTintChanged(WearableType.SHIRT, 0.9f, 0.1f, 0.1f, shirtId)
        assertTrue(edited.isSlotDirty(WearableType.SHIRT, shirtId))

        // First reset restores saved baseline (0.1, 0.2, 0.4) and clears dirty state.
        val resetToSaved = edited.onResetWearableTint(WearableType.SHIRT, shirtId)
        assertFalse(resetToSaved.isSlotDirty(WearableType.SHIRT, shirtId))
        val restoredTint = AvatarLayerCompositor.extractWearableTint(
            WearableType.SHIRT,
            resetToSaved.activeWearableFor(WearableType.SHIRT, shirtId)!!.parameters,
        )
        assertEquals(0.1f, restoredTint.first, 1e-4f)
        assertEquals(0.2f, restoredTint.second, 1e-4f)
        assertEquals(0.4f, restoredTint.third, 1e-4f)

        // Second reset clears saved non-white tint to white (#FFFFFF) and marks dirty.
        val resetToWhite = resetToSaved.onResetWearableTint(WearableType.SHIRT, shirtId)
        assertTrue(resetToWhite.isSlotDirty(WearableType.SHIRT, shirtId))
        assertEquals(
            Triple(1f, 1f, 1f),
            AvatarLayerCompositor.extractWearableTint(
                WearableType.SHIRT,
                resetToWhite.activeWearableFor(WearableType.SHIRT, shirtId)!!.parameters,
            ),
        )

        // Undo via restoreSlotSnapshot restores pre-reset crimson draft and dirty state.
        val undone = resetToSaved.restoreSlotSnapshot(
            slot = WearableType.SHIRT,
            previousWearable = edited.activeWearableFor(WearableType.SHIRT, shirtId),
            previousParams = edited.params.copyOf(),
            wasSlotDirty = true,
            itemId = shirtId,
        )
        assertTrue(undone.isSlotDirty(WearableType.SHIRT, shirtId))
        val undoneTint = AvatarLayerCompositor.extractWearableTint(
            WearableType.SHIRT,
            undone.activeWearableFor(WearableType.SHIRT, shirtId)!!.parameters,
        )
        assertEquals(0.9f, undoneTint.first, 1e-4f)
        assertEquals(0.1f, undoneTint.second, 1e-4f)
        assertEquals(0.1f, undoneTint.third, 1e-4f)
    }

    @Test
    fun stackableTattooLayersMaintainPerLayerTintIsolation() {
        val layerA = UUID.fromString("33333333-0001-4001-8001-000000000001")
        val layerB = UUID.fromString("33333333-0002-4002-8002-000000000002")
        val order = listOf(layerA, layerB)
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = UUID.randomUUID(),
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )
        state = state.onWearableLoaded(WearableType.TATTOO, LLWearable.createDefault(WearableType.TATTOO, "Arm Ink"), layerA, order)
        state = state.onWearableLoaded(WearableType.TATTOO, LLWearable.createDefault(WearableType.TATTOO, "Back Ink"), layerB, order)

        state = state.onWearableTintChanged(WearableType.TATTOO, 0.8f, 0.2f, 0.3f, layerA)

        assertTrue(state.isSlotDirty(WearableType.TATTOO, layerA))
        assertFalse(state.isSlotDirty(WearableType.TATTOO, layerB))
        assertEquals(
            Triple(0.8f, 0.2f, 0.3f),
            AvatarLayerCompositor.extractWearableTint(
                WearableType.TATTOO,
                state.activeWearableFor(WearableType.TATTOO, layerA)!!.parameters,
            ),
        )
        assertEquals(
            Triple(1f, 1f, 1f),
            AvatarLayerCompositor.extractWearableTint(
                WearableType.TATTOO,
                state.activeWearableFor(WearableType.TATTOO, layerB)!!.parameters,
            ),
        )
    }
}

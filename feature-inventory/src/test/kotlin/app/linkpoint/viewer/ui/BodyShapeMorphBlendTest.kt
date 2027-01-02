package app.linkpoint.viewer.ui

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID
import kotlin.math.roundToInt

class BodyShapeMorphBlendTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private fun hydratedState(
        params: ByteArray = VisualParams.defaultParams(),
    ): BodyShapeEditorState = BodyShapeEditorState.initial(
        AvatarAppearanceState(
            avatarId = UUID.randomUUID(),
            visualParams = params.copyOf(),
            revision = 1L,
        ),
    )

    @Test
    fun `applying proportional preset records one undoable step and preserves non-shape slots`() {
        val base = VisualParams.defaultParams()
        val skinIdx = VisualParams.wireIndicesFor(WearableType.SKIN).first()
        base[skinIdx] = 200.toByte()

        val controller = AppearanceDraftController()
        controller.bindSelfId(
            selfId = UUID.randomUUID(),
            appearance = AvatarAppearanceState(avatarId = UUID.randomUUID(), visualParams = base, revision = 1L),
        )
        val beforeParams = controller.state.value.params.copyOf()
        val presetParams = BodyShapeEditorLogic.presetParams(BodyShapePresetId.TALL, isMale = false)

        val afterPreset = controller.onApplyShapePreset(presetParams)
        assertTrue(afterPreset.canUndo)
        assertEquals(1, afterPreset.undoStack.size)
        assertEquals(200.toByte(), afterPreset.params[skinIdx])
        assertFalse(afterPreset.params.contentEquals(beforeParams))

        val undone = controller.onUndo()
        assertArrayEquals(beforeParams, undone.params)
        assertTrue(undone.canRedo)
    }

    @Test
    fun `two-shape linear byte interpolation respects blendFactor and preserves non-shape slots`() {
        val source = VisualParams.defaultParams()
        val target = VisualParams.defaultParams()
        source[VisualParams.IDX_HEIGHT] = 100.toByte()
        target[VisualParams.IDX_HEIGHT] = 200.toByte()

        val skinIdx = VisualParams.wireIndicesFor(WearableType.SKIN).first()
        source[skinIdx] = 42.toByte()
        target[skinIdx] = 240.toByte()

        val at0 = blendShapeParams(source, target, 0f)
        assertEquals(100, at0[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertEquals(42, at0[skinIdx].toInt() and 0xFF)

        val at35 = blendShapeParams(source, target, 0.35f)
        assertEquals(135, at35[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertEquals(42, at35[skinIdx].toInt() and 0xFF)

        val at100 = blendShapeParams(source, target, 1.0f)
        assertEquals(200, at100[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertEquals(42, at100[skinIdx].toInt() and 0xFF)
    }

    @Test
    fun `category locks prevent locked sliders from interpolating`() {
        val source = VisualParams.defaultParams()
        val target = VisualParams.defaultParams()
        source[VisualParams.IDX_HEAD_SIZE] = 80.toByte()
        target[VisualParams.IDX_HEAD_SIZE] = 220.toByte()
        source[VisualParams.IDX_LEG_LENGTH] = 90.toByte()
        target[VisualParams.IDX_LEG_LENGTH] = 190.toByte()

        val blended = blendShapeParams(
            sourceParams = source,
            targetParams = target,
            blendFactor = 0.5f,
            lockedCategories = ShapeMorphLockGroup.FACE.categories,
        )
        assertEquals(80, blended[VisualParams.IDX_HEAD_SIZE].toInt() and 0xFF)
        assertEquals(140, blended[VisualParams.IDX_LEG_LENGTH].toInt() and 0xFF)
    }

    @Test
    fun `sex mismatch blocks preview and apply until explicitly confirmed`() {
        val femaleParams = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_MALE] = 0.toByte()
            this[VisualParams.IDX_HEIGHT] = 100.toByte()
        }
        val maleTarget = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_MALE] = 255.toByte()
            this[VisualParams.IDX_HEIGHT] = 200.toByte()
        }
        val targetWearable = LLWearable.createDefault(WearableType.SHAPE, name = "Male Shape")

        val initial = hydratedState(femaleParams)
        val loaded = initial.onMorphTargetLoaded(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Male Shape",
            wearable = targetWearable,
            targetParams = maleTarget,
        )
        assertTrue(loaded.morphBlend.isSexMismatch(loaded.isMale))
        assertFalse(loaded.morphBlend.canScrubOrApply(loaded.isMale))
        assertArrayEquals(femaleParams, loaded.previewParams)

        // Attempting to scrub or apply before confirmation is a no-op
        val blockedScrub = loaded.onMorphBlendFactorChanged(0.5f)
        assertEquals(0f, blockedScrub.morphBlend.blendFactor, 0.0001f)
        assertArrayEquals(femaleParams, blockedScrub.params)

        val confirmed = loaded.onConfirmMorphSexMismatch().onMorphBlendFactorChanged(0.5f)
        assertTrue(confirmed.morphBlend.canScrubOrApply(confirmed.isMale))
        assertEquals(150, confirmed.previewParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        // Active draft params remain untouched until Apply Blend
        assertArrayEquals(femaleParams, confirmed.params)
        assertTrue(confirmed.dirtySlots.isEmpty())
    }

    @Test
    fun `canceling morph blend or encountering fetch error preserves params and dirtySlots`() {
        val base = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 110.toByte()
        }
        val target = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 210.toByte()
        }
        val targetWearable = LLWearable.createDefault(WearableType.SHAPE, name = "Target")
        val initial = hydratedState(base)

        val failed = initial.onMorphTargetLoadFailed(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Broken",
            errorMessage = "Network timeout",
        )
        assertArrayEquals(base, failed.params)
        assertTrue(failed.dirtySlots.isEmpty())
        assertEquals("Network timeout", failed.morphBlend.errorMessage)

        val scrubbing = initial
            .onMorphTargetLoaded(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Target",
                wearable = targetWearable,
                targetParams = target,
                initialBlendFactor = 0.5f,
            )
        assertEquals(160, scrubbing.previewParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertArrayEquals(base, scrubbing.params)
        assertTrue(scrubbing.dirtySlots.isEmpty())

        val cancelled = scrubbing.onCancelMorphBlend()
        assertFalse(cancelled.morphBlend.active)
        assertArrayEquals(base, cancelled.params)
        assertArrayEquals(base, cancelled.previewParams)
        assertTrue(cancelled.dirtySlots.isEmpty())
    }

    @Test
    fun `apply blend commits interpolated bytes as one undoable step`() {
        val base = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 100.toByte()
            this[VisualParams.IDX_TORSO_LENGTH] = 80.toByte()
        }
        val target = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 200.toByte()
            this[VisualParams.IDX_TORSO_LENGTH] = 180.toByte()
        }
        val targetWearable = LLWearable.createDefault(WearableType.SHAPE, name = "Tall Base")

        val committed = hydratedState(base)
            .onMorphTargetLoaded(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Tall Base",
                wearable = targetWearable,
                targetParams = target,
                initialBlendFactor = 0.4f,
            )
            .onToggleMorphLockGroup(ShapeMorphLockGroup.TORSO)
            .onApplyMorphBlend()

        assertFalse(committed.morphBlend.active)
        assertEquals((100 + 100 * 0.4f).roundToInt(), committed.params[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertEquals(80, committed.params[VisualParams.IDX_TORSO_LENGTH].toInt() and 0xFF)
        assertTrue(committed.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertEquals(1, committed.undoStack.size)

        val undone = committed.onUndo()
        assertArrayEquals(base, undone.params)
        assertTrue(undone.canRedo)
    }

    @Test
    fun `appearance update resets active morph blend when clean shape changes and preserves it on unchanged shape echo`() {
        val avatarId = UUID.randomUUID()
        val base = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 100.toByte()
        }
        val morphTarget = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 200.toByte()
        }
        val serverChangedShape = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 140.toByte()
        }
        val targetWearable = LLWearable.createDefault(WearableType.SHAPE, name = "Tall Target")

        val scrubbing = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = base.copyOf(), revision = 1L),
        ).onMorphTargetLoaded(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Tall Target",
            wearable = targetWearable,
            targetParams = morphTarget,
            initialBlendFactor = 0.5f,
        )
        assertTrue(scrubbing.morphBlend.active)
        assertEquals(150, scrubbing.previewParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)

        // Echo with new revision and identical SHAPE bytes keeps active morph blend.
        val afterEcho = scrubbing.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = base.copyOf(), revision = 2L),
        )
        assertTrue(afterEcho.morphBlend.active)
        assertEquals(150, afterEcho.previewParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)

        // Authoritative appearance update changing SHAPE clears morph blend and unblends previewParams.
        val afterShapeChange = afterEcho.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = serverChangedShape.copyOf(), revision = 3L),
        )
        assertEquals(BodyShapeMorphBlendState(), afterShapeChange.morphBlend)
        assertFalse(afterShapeChange.morphBlend.active)
        assertArrayEquals(serverChangedShape, afterShapeChange.params)
        assertArrayEquals(serverChangedShape, afterShapeChange.previewParams)
    }

    @Test
    fun `saving or discarding shape resets morph blend while non-shape save and discard preserve it`() {
        val shapeId = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        var base = VisualParams.defaultParams()
        base = VisualParams.writeSlider(base, heightSpec, 0.40f)
        base = VisualParams.writeSlider(base, shirtSpec, 0.30f)
        val morphTargetParams = VisualParams.writeSlider(base, heightSpec, 0.90f)

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, name = "Base Shape")
            .withSliderNormalized(heightSpec, 0.40f)
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, name = "Saved Shape")
            .withSliderNormalized(heightSpec, 0.65f)
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, name = "Base Shirt")
            .withSliderNormalized(shirtSpec, 0.30f)
        val savedShirt = LLWearable.createDefault(WearableType.SHIRT, name = "Saved Shirt")
            .withSliderNormalized(shirtSpec, 0.75f)
        val targetWearable = LLWearable.createDefault(WearableType.SHAPE, name = "Morph Target")

        val scrubbingWithShirtEdit = hydratedState(base)
            .onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
            .onWearableLoaded(WearableType.SHIRT, baseShirt, shirtId)
            .onSliderCommitted(shirtSpec, 0.75f, shirtId)
            .onMorphTargetLoaded(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Morph Target",
                wearable = targetWearable,
                targetParams = morphTargetParams,
                initialBlendFactor = 0.5f,
            )
        assertTrue(scrubbingWithShirtEdit.morphBlend.active)
        assertFalse(scrubbingWithShirtEdit.previewParams.contentEquals(scrubbingWithShirtEdit.params))

        // Saving a non-shape slot preserves active morphBlend.
        val afterShirtSaved = scrubbingWithShirtEdit.onWearableSaved(
            slot = WearableType.SHIRT,
            savedWearable = savedShirt,
            itemId = shirtId,
        )
        assertEquals(scrubbingWithShirtEdit.morphBlend, afterShirtSaved.morphBlend)
        assertTrue(afterShirtSaved.morphBlend.active)
        assertFalse(afterShirtSaved.previewParams.contentEquals(afterShirtSaved.params))

        // Discarding a non-shape slot preserves active morphBlend.
        val afterShirtDiscarded = scrubbingWithShirtEdit.onWearableDiscarded(
            slot = WearableType.SHIRT,
            itemId = shirtId,
        )
        assertEquals(scrubbingWithShirtEdit.morphBlend, afterShirtDiscarded.morphBlend)
        assertTrue(afterShirtDiscarded.morphBlend.active)
        assertFalse(afterShirtDiscarded.previewParams.contentEquals(afterShirtDiscarded.params))

        // Saving SHAPE resets morphBlend and immediately restores unblended previewParams.
        val afterShapeSaved = scrubbingWithShirtEdit.onWearableSaved(
            slot = WearableType.SHAPE,
            savedWearable = savedShape,
            itemId = shapeId,
        )
        assertEquals(BodyShapeMorphBlendState(), afterShapeSaved.morphBlend)
        assertFalse(afterShapeSaved.morphBlend.active)
        assertArrayEquals(afterShapeSaved.params, afterShapeSaved.previewParams)

        // Discarding SHAPE resets morphBlend and immediately restores unblended previewParams.
        val afterShapeDiscarded = scrubbingWithShirtEdit.onWearableDiscarded(
            slot = WearableType.SHAPE,
            itemId = shapeId,
        )
        assertEquals(BodyShapeMorphBlendState(), afterShapeDiscarded.morphBlend)
        assertFalse(afterShapeDiscarded.morphBlend.active)
        assertArrayEquals(afterShapeDiscarded.params, afterShapeDiscarded.previewParams)
    }
}

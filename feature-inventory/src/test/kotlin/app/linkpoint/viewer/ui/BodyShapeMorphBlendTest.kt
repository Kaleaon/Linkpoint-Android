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
}

package app.linkpoint.viewer.ui

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.resolveAppLocaleCatalogFile
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.SliderNumericInputMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.viewer.uistate.R as UiStateR

class BodyShapeEditorTest {

    @Test
    fun categoryChipFilteringCoversAllCategoriesWithNonEmptySliders() {
        val expected =
            listOf(
                "Body",
                "Torso",
                "Legs",
                "Head",
                "Eyes",
                "Ears",
                "Nose",
                "Mouth",
                "Chin",
            )
        assertEquals(expected, BodyShapeEditorLogic.categories)
        for (cat in expected) {
            val sliders = BodyShapeEditorLogic.slidersForCategory(cat)
            assertTrue("Category $cat must expose sliders", sliders.isNotEmpty())
            assertTrue("All sliders in $cat must match category", sliders.all { it.category == cat })
            assertTrue(BodyShapeEditorLogic.categoryLabelRes(cat) != 0)
        }
        val headLabels = BodyShapeEditorLogic.slidersForCategory("Head").map { it.label }
        assertTrue(
            headLabels.containsAll(
                listOf("Head Size", "Head Shape", "Head Length", "Egg Head", "Head Stretch", "Face Shear"),
            ),
        )
    }

    @Test
    fun dirtyStateDetectionTracksSliderEditsAndClearsWhenRestored() {
        val baseline = VisualParams.defaultParams()
        assertFalse(BodyShapeEditorLogic.hasUnsavedChanges(baseline.copyOf(), baseline))

        val eggHead = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_EGG_HEAD }
        val edited = VisualParams.writeSlider(baseline, eggHead, 0.85f)
        assertTrue(BodyShapeEditorLogic.hasUnsavedChanges(edited, baseline))

        val restored = VisualParams.writeSlider(edited, eggHead, eggHead.defaultNormalized)
        assertFalse(BodyShapeEditorLogic.hasUnsavedChanges(restored, baseline))
    }

    @Test
    fun saveButtonDisabledForNoModifyShapesCleanStateOrInFlightSave() {
        assertTrue(
            BodyShapeEditorLogic.canSaveInPlace(hasUnsavedChanges = true, canModifyWornShape = true, saving = false),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveInPlace(hasUnsavedChanges = false, canModifyWornShape = true, saving = false),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveInPlace(hasUnsavedChanges = true, canModifyWornShape = false, saving = false),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveInPlace(hasUnsavedChanges = true, canModifyWornShape = true, saving = true),
        )
    }

    @Test
    fun outfitsAppearanceScreenWiresSaveSaveAsCategoryChipsAndLivePreview() {
        val screenSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(screenSrc.contains("appearance_save"))
        assertTrue(screenSrc.contains("shape_save_as_new"))
        assertTrue(screenSrc.contains("shape_reset_defaults"))
        assertTrue(screenSrc.contains("appearance_shape_category_row"))
        assertTrue(screenSrc.contains("appearance_shape_cat_chip_"))
        assertTrue(screenSrc.contains("shape_open_live_preview"))
        assertTrue(screenSrc.contains("saveAndSyncShape("))
        assertTrue(screenSrc.contains("worldTool = \"BODY_SHAPE\""))

        val stringsXml = resolveAppLocaleCatalogFile("src/main/res/values/strings_settings.xml").readText()
        assertNotNull(stringsXml)
        assertTrue(stringsXml.contains("settings_outfits_appearance_live_shape_morphs"))
        assertTrue(stringsXml.contains("settings_outfits_appearance_live_3d_preview"))
        assertTrue(stringsXml.contains("settings_outfits_appearance_save_as_new_shape"))
        assertTrue(stringsXml.contains("settings_outfits_reset_shape_undo"))
    }

    @Test
    fun dragCoalescingRecordsSingleUndoStepForContinuousSliderDrag() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 128.toByte() }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseline, revision = 1L),
        )

        // Simulate a continuous multi-tick drag from 50% -> 60% -> 70% -> 80%.
        state = state.onSliderChanged(heightSpec, 0.60f)
        state = state.onSliderChanged(heightSpec, 0.70f)
        state = state.onSliderChanged(heightSpec, 0.80f)
        assertTrue("Drag anchor should be captured before pointer release", state.dragStartSnapshot != null)
        assertEquals("Undo stack should remain empty until drag finishes", 0, state.undoStack.size)

        state = state.onSliderDragFinished()
        assertNull("Drag anchor should clear on finish", state.dragStartSnapshot)
        assertEquals("Entire continuous drag must coalesce into 1 undo step", 1, state.undoStack.size)
        assertEquals((0.80f * 255f).roundToInt().toByte(), state.params[VisualParams.IDX_HEIGHT])

        // Single Undo reverts all the way back to the pre-drag baseline (128).
        state = state.onUndo()
        assertEquals(128.toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertFalse("Undoing back to initial state should clear dirty flag", state.dirty)
        assertEquals(0, state.undoStack.size)
        assertEquals(1, state.redoStack.size)

        // Single Redo restores the post-drag value (80%).
        state = state.onRedo()
        assertEquals((0.80f * 255f).roundToInt().toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertTrue(state.dirty)
        assertEquals(1, state.undoStack.size)
        assertEquals(0, state.redoStack.size)
    }

    @Test
    fun historyStacksAreBoundedToFiftyStepsForUndoAndRedo() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111102")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams()
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseline, revision = 1L),
        )

        // Commit 65 distinct edits -> undoStack caps at 50.
        for (i in 1..65) {
            state = state.onSliderCommitted(heightSpec, (i % 100) / 100f)
        }
        assertEquals(BodyShapeEditorState.MAX_HISTORY_STEPS, state.undoStack.size)
        assertEquals(0, state.redoStack.size)

        // Undo all 50 steps -> redoStack caps at 50 and undoStack empties.
        for (i in 1..60) {
            state = state.onUndo()
        }
        assertEquals(0, state.undoStack.size)
        assertEquals(BodyShapeEditorState.MAX_HISTORY_STEPS, state.redoStack.size)

        // Redo all 50 steps -> undoStack returns to 50 and redoStack empties.
        for (i in 1..60) {
            state = state.onRedo()
        }
        assertEquals(BodyShapeEditorState.MAX_HISTORY_STEPS, state.undoStack.size)
        assertEquals(0, state.redoStack.size)
    }

    @Test
    fun singleSliderBaselineResetRestoresOnlyThatSliderAndRecordsOneUndoStep() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }
        val baseline = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 100.toByte()
            it[VisualParams.IDX_HEAD_SIZE] = 140.toByte()
        }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseline, revision = 1L),
        )

        state = state.onSliderCommitted(heightSpec, 0.90f)
        state = state.onSliderCommitted(headSpec, 0.20f)
        val editedHeadByte = state.params[VisualParams.IDX_HEAD_SIZE]
        assertTrue(state.isSliderModifiedFromBaseline(heightSpec))
        assertTrue(state.isSliderModifiedFromBaseline(headSpec))
        assertEquals(2, state.undoStack.size)

        // Reset only Height to baseline -> Head Size stays edited and 1 undo step is recorded.
        state = state.onResetSliderToBaseline(heightSpec)
        assertEquals(100.toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertEquals(editedHeadByte, state.params[VisualParams.IDX_HEAD_SIZE])
        assertFalse(state.isSliderModifiedFromBaseline(heightSpec))
        assertTrue(state.isSliderModifiedFromBaseline(headSpec))
        assertTrue(state.dirty)
        assertEquals(3, state.undoStack.size)

        // Undoing the reset brings Height back to 0.90f.
        state = state.onUndo()
        assertEquals((0.90f * 255f).roundToInt().toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertEquals(editedHeadByte, state.params[VisualParams.IDX_HEAD_SIZE])

        // Resetting both sliders back to baseline clears dirty state.
        state = state.onResetSliderToBaseline(heightSpec)
        state = state.onResetSliderToBaseline(headSpec)
        assertFalse(state.isSliderModifiedFromBaseline(heightSpec))
        assertFalse(state.isSliderModifiedFromBaseline(headSpec))
        assertFalse(state.hasAnyDirty)
    }

    @Test
    fun newEditClearsRedoStackAndSyncOrDiscardResetsHistoryAndCompare() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111104")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 120.toByte() }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseline, revision = 1L),
        )

        state = state.onSliderCommitted(heightSpec, 0.70f)
        state = state.onSliderCommitted(heightSpec, 0.85f)
        state = state.onUndo()
        assertEquals(1, state.redoStack.size)

        // New edit clears redoStack.
        state = state.onSliderCommitted(heightSpec, 0.30f)
        assertEquals(0, state.redoStack.size)
        assertFalse(state.canRedo)

        // Sync to grid clears undoStack, redoStack, and comparingBaseline.
        state = state.onToggleCompareBaseline()
        assertTrue(state.comparingBaseline)
        val synced = state.onSyncedToGrid()
        assertTrue(synced.undoStack.isEmpty())
        assertTrue(synced.redoStack.isEmpty())
        assertFalse(synced.comparingBaseline)

        // Discard all clears undoStack, redoStack, and comparingBaseline.
        val discarded = state.onDiscardAll()
        assertTrue(discarded.undoStack.isEmpty())
        assertTrue(discarded.redoStack.isEmpty())
        assertFalse(discarded.comparingBaseline)
    }

    @Test
    fun comparingBaselineIsIsolatedFromDirtySlotsAndHistory() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111105")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 110.toByte() }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseline, revision = 1L),
        )

        state = state.onSliderCommitted(heightSpec, 0.80f)
        val editedByte = state.params[VisualParams.IDX_HEIGHT]
        val expectedDirtySlots = setOf(WearableType.SHAPE to null)
        assertEquals(expectedDirtySlots, state.dirtySlots)
        assertEquals(1, state.undoStack.size)

        // Toggling Compare shows baseline in previewParams without losing edits, dirtySlots, or history.
        state = state.onToggleCompareBaseline()
        assertTrue(state.comparingBaseline)
        assertEquals(110.toByte(), state.previewParams[VisualParams.IDX_HEIGHT])
        assertEquals(editedByte, state.params[VisualParams.IDX_HEIGHT])
        assertEquals(expectedDirtySlots, state.dirtySlots)
        assertTrue(state.hasAnyDirty)
        assertEquals(1, state.undoStack.size)

        // Toggling Compare off restores live edited previewParams.
        state = state.onToggleCompareBaseline()
        assertFalse(state.comparingBaseline)
        assertEquals(editedByte, state.previewParams[VisualParams.IDX_HEIGHT])
        assertEquals(expectedDirtySlots, state.dirtySlots)
    }

    @Test
    fun numericInputParserClampsPercentAndSignedMetersRanges() {
        assertEquals(0.75f, AccessibleControlsDefaults.parseSliderNumericInput("75", SliderNumericInputMode.INTEGER_0_TO_100)!!, 1e-4f)
        assertEquals(0.0f, AccessibleControlsDefaults.parseSliderNumericInput("-15", SliderNumericInputMode.INTEGER_0_TO_100)!!, 1e-4f)
        assertEquals(1.0f, AccessibleControlsDefaults.parseSliderNumericInput("250", SliderNumericInputMode.INTEGER_0_TO_100)!!, 1e-4f)
        assertNull(AccessibleControlsDefaults.parseSliderNumericInput("   ", SliderNumericInputMode.INTEGER_0_TO_100))

        assertEquals(0.5f, AccessibleControlsDefaults.parseSliderNumericInput("0.00", SliderNumericInputMode.SIGNED_METERS_2M)!!, 1e-4f)
        assertEquals(1.0f, AccessibleControlsDefaults.parseSliderNumericInput("3.5", SliderNumericInputMode.SIGNED_METERS_2M)!!, 1e-4f)
        assertEquals(0.0f, AccessibleControlsDefaults.parseSliderNumericInput("-5.0", SliderNumericInputMode.SIGNED_METERS_2M)!!, 1e-4f)
        assertEquals(0.75f, AccessibleControlsDefaults.parseSliderNumericInput("+1.00", SliderNumericInputMode.SIGNED_METERS_2M)!!, 1e-4f)
    }

    @Test
    fun numericInputFormatsParsesAndFiltersAcrossGermanFrenchAndArabicLocales() {
        val arLocale = Locale.forLanguageTag("ar")
        val arEgLocale = Locale.forLanguageTag("ar-EG")

        // German and French use comma decimal separators for SIGNED_METERS_2M.
        assertEquals("1,00", AccessibleControlsDefaults.formatSliderNumericInput(0.75f, SliderNumericInputMode.SIGNED_METERS_2M, Locale.GERMANY))
        assertEquals("-1,00", AccessibleControlsDefaults.formatSliderNumericInput(0.25f, SliderNumericInputMode.SIGNED_METERS_2M, Locale.FRANCE))
        assertEquals("0,00", AccessibleControlsDefaults.formatSliderNumericInput(0.501f, SliderNumericInputMode.SIGNED_METERS_2M, Locale.GERMANY))

        // Arabic locale formats and round-trips cleanly.
        val formattedAr = AccessibleControlsDefaults.formatSliderNumericInput(0.75f, SliderNumericInputMode.SIGNED_METERS_2M, arLocale)
        assertEquals(String.format(arLocale, "%.2f", 1.0f), formattedAr)
        assertEquals(0.75f, AccessibleControlsDefaults.parseSliderNumericInput(formattedAr, SliderNumericInputMode.SIGNED_METERS_2M, arLocale)!!, 1e-4f)

        val formattedArEg = AccessibleControlsDefaults.formatSliderNumericInput(0.25f, SliderNumericInputMode.SIGNED_METERS_2M, arEgLocale)
        assertEquals(String.format(arEgLocale, "%.2f", -1.0f), formattedArEg)
        assertEquals(0.25f, AccessibleControlsDefaults.parseSliderNumericInput(formattedArEg, SliderNumericInputMode.SIGNED_METERS_2M, arEgLocale)!!, 1e-4f)

        // Parsing accepts German/French comma, Unicode minus, Arabic-Indic digits, Arabic decimal separator, and directional marks.
        assertEquals(0.75f, AccessibleControlsDefaults.parseSliderNumericInput("1,00", SliderNumericInputMode.SIGNED_METERS_2M, Locale.GERMANY)!!, 1e-4f)
        assertEquals(0.25f, AccessibleControlsDefaults.parseSliderNumericInput("\u22121,00", SliderNumericInputMode.SIGNED_METERS_2M, Locale.FRANCE)!!, 1e-4f)
        assertEquals(0.75f, AccessibleControlsDefaults.parseSliderNumericInput("\u200F١٫٠٠\u200E", SliderNumericInputMode.SIGNED_METERS_2M, arLocale)!!, 1e-4f)
        assertEquals(0.25f, AccessibleControlsDefaults.parseSliderNumericInput("\u061C\u2212١٫٠٠", SliderNumericInputMode.SIGNED_METERS_2M, arLocale)!!, 1e-4f)
        assertEquals(0.75f, AccessibleControlsDefaults.parseSliderNumericInput("٧٥", SliderNumericInputMode.INTEGER_0_TO_100, arLocale)!!, 1e-4f)

        // Inline text filter preserves localized signs/separators and strips directional marks before maxLen.
        val pastedRtl = "\u200F\u200F\u061C\u2212١٫٢٥\u200E"
        val filteredRtl = AccessibleControlsDefaults.filterSliderNumericInput(pastedRtl, SliderNumericInputMode.SIGNED_METERS_2M, arLocale)
        assertEquals("\u2212١٫٢٥", filteredRtl)
        assertEquals(0.1875f, AccessibleControlsDefaults.parseSliderNumericInput(filteredRtl, SliderNumericInputMode.SIGNED_METERS_2M, arLocale)!!, 1e-4f)

        assertEquals("\u22121,25", AccessibleControlsDefaults.filterSliderNumericInput(" \u22121,25 m ", SliderNumericInputMode.SIGNED_METERS_2M, Locale.GERMANY))
        assertEquals("٧٥٥", AccessibleControlsDefaults.filterSliderNumericInput("\u200F٧٥٫٥\u200E", SliderNumericInputMode.INTEGER_0_TO_100, arLocale))
        assertEquals("\u2212٧٥", AccessibleControlsDefaults.filterSliderNumericInput("\u200F\u200F\u2212٧٥\u200E", SliderNumericInputMode.INTEGER_0_TO_100, arLocale))
    }

    @Test
    fun sliderNumericKeyboardOptionsSelectsTextForSignedAndNumericForNonNegative() {
        val signedInline = AccessibleControlsDefaults.sliderNumericKeyboardOptions(
            allowsNegative = true,
            allowsDecimal = true,
            imeAction = ImeAction.Done,
        )
        assertEquals(KeyboardType.Text, signedInline.keyboardType)
        assertEquals(false, signedInline.autoCorrectEnabled)
        assertEquals(ImeAction.Done, signedInline.imeAction)

        val signedDialog = AccessibleControlsDefaults.sliderNumericKeyboardOptions(
            allowsNegative = true,
        )
        assertEquals(KeyboardType.Text, signedDialog.keyboardType)
        assertEquals(false, signedDialog.autoCorrectEnabled)
        assertEquals(ImeAction.Unspecified, signedDialog.imeAction)

        val nonNegativeDecimal = AccessibleControlsDefaults.sliderNumericKeyboardOptions(
            allowsNegative = false,
            allowsDecimal = true,
        )
        assertEquals(KeyboardType.Decimal, nonNegativeDecimal.keyboardType)
        assertEquals(ImeAction.Unspecified, nonNegativeDecimal.imeAction)

        val nonNegativeInteger = AccessibleControlsDefaults.sliderNumericKeyboardOptions(
            allowsNegative = false,
            allowsDecimal = false,
            imeAction = ImeAction.Done,
        )
        assertEquals(KeyboardType.Number, nonNegativeInteger.keyboardType)
        assertEquals(ImeAction.Done, nonNegativeInteger.imeAction)
    }

    @Test
    fun shapeUndoRedoAfterSavingNonShapeWearablesPreservesSavedSkinAndClothing() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111111")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111101")
        val skinId = UUID.fromString("33333333-1111-4111-8111-111111111102")
        val shirtId = UUID.fromString("33333333-1111-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 110.toByte()
            it[skinSpec.paramIndex] = 80.toByte()
            it[shirtSpec.paramIndex] = 90.toByte()
        }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape", seedVisualParams = initialParams)
        val savedSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin", seedVisualParams = initialParams)
        val savedShirt = LLWearable.createDefault(WearableType.SHIRT, "Base Shirt", seedVisualParams = initialParams)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, savedSkin, skinId)
            .onWearableLoaded(WearableType.SHIRT, savedShirt, shirtId)

        val baselineHeightByte = state.params[heightSpec.paramIndex]

        // 1. Edit Shape.
        state = state.onSliderCommitted(heightSpec, 0.80f, itemId = shapeId)
        val editedHeightByte = state.params[heightSpec.paramIndex]

        // 2. Edit and save Skin while Shape remains dirty.
        val editedSkin = savedSkin.withSliderNormalized(skinSpec, 0.90f)
        val paramsWithSkin = VisualParams.writeSlider(state.params, skinSpec, 0.90f)
        state = state.onWearableEdited(WearableType.SKIN, editedSkin, paramsWithSkin, skinId)
        val savedSkinByte = state.params[skinSpec.paramIndex]
        state = state.onWearableSaved(WearableType.SKIN, editedSkin, itemId = skinId)

        // 3. Edit and save Shirt while Shape remains dirty.
        val editedShirt = savedShirt.withSliderNormalized(shirtSpec, 0.85f)
        val paramsWithShirt = VisualParams.writeSlider(state.params, shirtSpec, 0.85f)
        state = state.onWearableEdited(WearableType.SHIRT, editedShirt, paramsWithShirt, shirtId)
        val savedShirtByte = state.params[shirtSpec.paramIndex]
        state = state.onWearableSaved(WearableType.SHIRT, editedShirt, itemId = shirtId)

        assertEquals(setOf(WearableType.SHAPE to shapeId), state.dirtySlots)
        assertTrue(state.canUndo)

        // 4. Undo Shape -> only Shape reverts; saved Skin & Shirt remain intact and clean.
        state = state.onUndo()
        assertEquals(baselineHeightByte, state.params[heightSpec.paramIndex])
        assertEquals(savedSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(savedShirtByte, state.params[shirtSpec.paramIndex])
        assertEquals(savedSkinByte, state.baselineParams!![skinSpec.paramIndex])
        assertEquals(savedShirtByte, state.baselineParams!![shirtSpec.paramIndex])
        assertEquals(editedSkin, state.draftWearables[WearableType.SKIN to skinId])
        assertEquals(editedShirt, state.draftWearables[WearableType.SHIRT to shirtId])
        assertEquals(emptySet<Pair<WearableType, UUID?>>(), state.dirtySlots)
        assertFalse(state.dirty)
        assertFalse(state.hasAnyDirty)
        assertFalse(state.canRevert)
        assertFalse(state.canCompare)

        // 5. Redo Shape -> Shape edit returns; saved Skin & Shirt remain untouched.
        state = state.onRedo()
        assertEquals(editedHeightByte, state.params[heightSpec.paramIndex])
        assertEquals(savedSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(savedShirtByte, state.params[shirtSpec.paramIndex])
        assertEquals(savedSkinByte, state.baselineParams!![skinSpec.paramIndex])
        assertEquals(savedShirtByte, state.baselineParams!![shirtSpec.paramIndex])
        assertEquals(editedSkin, state.draftWearables[WearableType.SKIN to skinId])
        assertEquals(editedShirt, state.draftWearables[WearableType.SHIRT to shirtId])
        assertEquals(setOf(WearableType.SHAPE to shapeId), state.dirtySlots)
        assertTrue(state.dirty)
        assertTrue(state.canRevert)
        assertTrue(state.canCompare)
    }

    @Test
    fun shapeUndoRedoAfterDiscardingNonShapeDraftDoesNotRestoreDiscardedWearable() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111112")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111104")
        val skinId = UUID.fromString("33333333-1111-4111-8111-111111111105")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 115.toByte()
            it[skinSpec.paramIndex] = 70.toByte()
        }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape", seedVisualParams = initialParams)
        val savedSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin", seedVisualParams = initialParams)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, savedSkin, skinId)

        val baselineHeightByte = state.params[heightSpec.paramIndex]
        val baselineSkinByte = state.params[skinSpec.paramIndex]

        // 1. Edit Skin first so a naive cross-slot snapshot would capture the dirty Skin draft.
        val editedSkin = savedSkin.withSliderNormalized(skinSpec, 0.92f)
        state = state.onWearableEdited(
            WearableType.SKIN,
            editedSkin,
            VisualParams.writeSlider(state.params, skinSpec, 0.92f),
            skinId,
        )

        // 2. Edit Shape (both committed step and in-progress drag anchor).
        state = state.onSliderCommitted(heightSpec, 0.72f, itemId = shapeId)
        val firstShapeByte = state.params[heightSpec.paramIndex]
        state = state.onSliderChanged(heightSpec, 0.90f, itemId = shapeId)
        val secondShapeByte = state.params[heightSpec.paramIndex]

        // 3. Discard Skin draft while Shape remains dirty.
        state = state.onWearableDiscarded(WearableType.SKIN, skinId)
        assertEquals(baselineSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(savedSkin, state.draftWearables[WearableType.SKIN to skinId])
        assertEquals(setOf(WearableType.SHAPE to shapeId), state.dirtySlots)

        // 4. Undo active drag and committed edit -> Skin stays discarded at baseline.
        state = state.onUndo()
        assertEquals(firstShapeByte, state.params[heightSpec.paramIndex])
        assertEquals(baselineSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(savedSkin, state.draftWearables[WearableType.SKIN to skinId])
        assertEquals(setOf(WearableType.SHAPE to shapeId), state.dirtySlots)

        state = state.onUndo()
        assertEquals(baselineHeightByte, state.params[heightSpec.paramIndex])
        assertEquals(baselineSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(savedSkin, state.draftWearables[WearableType.SKIN to skinId])
        assertEquals(emptySet<Pair<WearableType, UUID?>>(), state.dirtySlots)
        assertFalse(state.dirty)
        assertFalse(state.canRevert)
        assertFalse(state.canCompare)

        // 5. Redo restores Shape steps without resurrecting the discarded Skin draft.
        state = state.onRedo()
        state = state.onRedo()
        assertEquals(secondShapeByte, state.params[heightSpec.paramIndex])
        assertEquals(baselineSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(savedSkin, state.draftWearables[WearableType.SKIN to skinId])
        assertEquals(setOf(WearableType.SHAPE to shapeId), state.dirtySlots)
        assertTrue(state.dirty)
    }

    @Test
    fun shapeUndoToBaselineWhileNonShapeWearableRemainsDirtyPreservesNonShapeStateAndDirtyFlags() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111113")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111106")
        val skinId = UUID.fromString("33333333-1111-4111-8111-111111111107")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 120.toByte()
            it[skinSpec.paramIndex] = 65.toByte()
        }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape", seedVisualParams = initialParams)
        val savedSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin", seedVisualParams = initialParams)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, savedSkin, skinId)

        val baselineHeightByte = state.params[heightSpec.paramIndex]

        // Edit Shape, then edit Skin and leave Skin dirty.
        state = state.onSliderCommitted(heightSpec, 0.82f, itemId = shapeId)
        val editedHeightByte = state.params[heightSpec.paramIndex]
        val editedSkin = savedSkin.withSliderNormalized(skinSpec, 0.94f)
        state = state.onWearableEdited(
            WearableType.SKIN,
            editedSkin,
            VisualParams.writeSlider(state.params, skinSpec, 0.94f),
            skinId,
        )
        val editedSkinByte = state.params[skinSpec.paramIndex]

        // Undo Shape back to baseline while Skin is still dirty.
        state = state.onUndo()
        assertEquals(baselineHeightByte, state.params[heightSpec.paramIndex])
        assertEquals(editedSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(editedSkin, state.draftWearables[WearableType.SKIN to skinId])
        assertEquals(setOf(WearableType.SKIN to skinId), state.dirtySlots)
        assertTrue(state.dirty)
        assertTrue(state.hasAnyDirty)
        assertFalse(state.canRevert)
        assertFalse(state.canCompare)
        assertFalse(state.onToggleCompareBaseline().comparingBaseline)
        assertFalse(state.setComparingBaseline(true).comparingBaseline)

        // Redo Shape restores Shape dirty state alongside Skin.
        state = state.onRedo()
        assertEquals(editedHeightByte, state.params[heightSpec.paramIndex])
        assertEquals(editedSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(editedSkin, state.draftWearables[WearableType.SKIN to skinId])
        assertEquals(setOf(WearableType.SHAPE to shapeId, WearableType.SKIN to skinId), state.dirtySlots)
        assertTrue(state.dirty)
        assertTrue(state.hasAnyDirty)
        assertTrue(state.canCompare)
    }

    @Test
    fun shapeUndoRebuildsShapeDraftFromSavedWearableWhenEditPrecededLoad() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111114")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111108")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val initialParams = VisualParams.defaultParams().also { it[heightSpec.paramIndex] = 105.toByte() }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Loaded Shape", seedVisualParams = initialParams)

        // Edit before onWearableLoaded(SHAPE) completes -> snapshot has null shape draft.
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        state = state.onSliderCommitted(heightSpec, 0.85f)
        state = state.onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)

        // Undo restores baseline params and rebuilds the shape draft aligned with params.
        state = state.onUndo()
        assertEquals(105.toByte(), state.params[heightSpec.paramIndex])
        val restoredDraft = state.draftWearables[WearableType.SHAPE to shapeId]
        assertNotNull(restoredDraft)
        assertEquals(
            VisualParams.readSlider(state.params, heightSpec),
            restoredDraft!!.readSliderNormalized(heightSpec),
            0.01f,
        )
        assertEquals(emptySet<Pair<WearableType, UUID?>>(), state.dirtySlots)
        assertFalse(state.dirty)
    }

    @Test
    fun nonShapeSliderAndWearableTransitionsDoNotRecordShapeHistoryOrClearRedo() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111115")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111109")
        val skinId = UUID.fromString("33333333-1111-4111-8111-111111111110")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 128.toByte()
            it[skinSpec.paramIndex] = 90.toByte()
        }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape", seedVisualParams = initialParams)
        val savedSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin", seedVisualParams = initialParams)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, savedSkin, skinId)

        // Create a redo step on Shape.
        state = state.onSliderCommitted(heightSpec, 0.78f, itemId = shapeId)
        state = state.onUndo()
        assertEquals(0, state.undoStack.size)
        assertEquals(1, state.redoStack.size)

        // Non-shape slider drag/commit/reset and wearable edit must not record shape history or clear redoStack.
        state = state.onSliderChanged(skinSpec, 0.80f, itemId = skinId)
        assertNull(state.dragStartSnapshot)
        state = state.onSliderDragFinished()
        assertEquals(0, state.undoStack.size)
        assertEquals(1, state.redoStack.size)

        state = state.onSliderCommitted(skinSpec, 0.88f, itemId = skinId)
        assertEquals(0, state.undoStack.size)
        assertEquals(1, state.redoStack.size)

        state = state.onResetSliderToBaseline(skinSpec, itemId = skinId)
        assertEquals(0, state.undoStack.size)
        assertEquals(1, state.redoStack.size)

        val editedSkin = savedSkin.withSliderNormalized(skinSpec, 0.95f)
        state = state.onWearableEdited(
            WearableType.SKIN,
            editedSkin,
            VisualParams.writeSlider(state.params, skinSpec, 0.95f),
            skinId,
        )
        assertEquals(0, state.undoStack.size)
        assertEquals(1, state.redoStack.size)

        // With only Skin dirty and zero Shape edits, Compare stays disabled and toggling is a no-op;
        // saving or discarding Skin preserves Shape redoStack and keeps comparingBaseline false.
        assertFalse(state.canCompare)
        val toggledCompare = state.onToggleCompareBaseline()
        assertFalse(toggledCompare.comparingBaseline)
        assertFalse(state.setComparingBaseline(true).comparingBaseline)
        val afterSave = toggledCompare.onWearableSaved(WearableType.SKIN, editedSkin, itemId = skinId)
        assertEquals(1, afterSave.redoStack.size)
        assertFalse(afterSave.comparingBaseline)

        val afterDiscard = toggledCompare.onWearableDiscarded(WearableType.SKIN, skinId)
        assertEquals(1, afterDiscard.redoStack.size)
        assertFalse(afterDiscard.comparingBaseline)
    }

    @Test
    fun copySaveTextureAndBodyShapeSliderPredicatesGateConnectionAndBusyState() {
        // Save As Copy button: requires connection, not loading/saving/syncing, and SHAPE or active wearable.
        assertTrue(
            BodyShapeEditorLogic.canSaveWearableAsCopy(
                isConnected = true,
                selectedSlot = WearableType.SHIRT,
                hasActiveWearable = true,
                loading = false,
                saving = false,
                syncActive = false,
            ),
        )
        assertTrue(
            BodyShapeEditorLogic.canSaveWearableAsCopy(
                isConnected = true,
                selectedSlot = WearableType.SHAPE,
                hasActiveWearable = false,
                loading = false,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableAsCopy(
                isConnected = false,
                selectedSlot = WearableType.SHIRT,
                hasActiveWearable = true,
                loading = false,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableAsCopy(
                isConnected = false,
                selectedSlot = WearableType.SHAPE,
                hasActiveWearable = true,
                loading = false,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableAsCopy(
                isConnected = true,
                selectedSlot = WearableType.SHIRT,
                hasActiveWearable = false,
                loading = false,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableAsCopy(
                isConnected = true,
                selectedSlot = WearableType.SHIRT,
                hasActiveWearable = true,
                loading = true,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableAsCopy(
                isConnected = true,
                selectedSlot = WearableType.SHIRT,
                hasActiveWearable = true,
                loading = false,
                saving = true,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canSaveWearableAsCopy(
                isConnected = true,
                selectedSlot = WearableType.SHIRT,
                hasActiveWearable = true,
                loading = false,
                saving = false,
                syncActive = true,
            ),
        )

        // Save As Copy dialog confirm button: requires connection, active wearable, and not saving/syncing.
        assertTrue(
            BodyShapeEditorLogic.canConfirmWearableCopySave(
                isConnected = true,
                hasActiveWearable = true,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canConfirmWearableCopySave(
                isConnected = false,
                hasActiveWearable = true,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canConfirmWearableCopySave(
                isConnected = true,
                hasActiveWearable = false,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canConfirmWearableCopySave(
                isConnected = true,
                hasActiveWearable = true,
                saving = true,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canConfirmWearableCopySave(
                isConnected = true,
                hasActiveWearable = true,
                saving = false,
                syncActive = true,
            ),
        )

        // Texture editing controls: require active wearable and not saving/syncing.
        assertTrue(
            BodyShapeEditorLogic.canEditWearableTextures(
                hasActiveWearable = true,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canEditWearableTextures(
                hasActiveWearable = false,
                saving = false,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canEditWearableTextures(
                hasActiveWearable = true,
                saving = true,
                syncActive = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.canEditWearableTextures(
                hasActiveWearable = true,
                saving = false,
                syncActive = true,
            ),
        )

        // BodyShapeStudio sliders: require hydrated state and no active sync.
        assertTrue(BodyShapeEditorLogic.canEditBodyShapeSliders(hydrated = true, isSyncInProgress = false))
        assertFalse(BodyShapeEditorLogic.canEditBodyShapeSliders(hydrated = false, isSyncInProgress = false))
        assertFalse(BodyShapeEditorLogic.canEditBodyShapeSliders(hydrated = true, isSyncInProgress = true))
        assertFalse(BodyShapeEditorLogic.canEditBodyShapeSliders(hydrated = false, isSyncInProgress = true))
    }

    @Test
    fun sliderSummaryResReturnsNoPreviewNoteOnlyForClassicMorphOnlyShapeSliders() {
        for (spec in VisualParams.EDITABLE_SLIDERS) {
            assertNull(
                "Expected no extra summary for active slider ${spec.label} (${spec.id})",
                BodyShapeEditorLogic.sliderSummaryRes(spec),
            )
        }

        // Hover is handled outside activeParams and must not receive the classic-morph-only note.
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        assertNull(BodyShapeEditorLogic.sliderSummaryRes(hoverSpec))

        // Safeguard: any future unmapped shape slider still displays the fallback no-preview note.
        val unmappedShapeSpec = ShapeSliderSpec(
            id = 9998,
            paramIndex = 0,
            label = "Future Unmapped Shape Slider",
            category = "Head",
            wearableType = WearableType.SHAPE,
            hasLocalVisualEffect = false,
        )
        assertEquals(
            UiStateR.string.settings_outfits_appearance_classic_morph_no_preview,
            BodyShapeEditorLogic.sliderSummaryRes(unmappedShapeSpec),
        )

        // Non-shape wearables must never receive the shape classic-morph-only note.
        val nonShapeSpec = ShapeSliderSpec(
            id = 999,
            paramIndex = 0,
            label = "Test Non-Shape",
            category = "Skin",
            wearableType = WearableType.SKIN,
            hasLocalVisualEffect = false,
        )
        assertNull(BodyShapeEditorLogic.sliderSummaryRes(nonShapeSpec))
    }

    @Test
    fun cleanWearableLoadDuringDirtyEditsSyncsLoadedSlotIntoParamsWithoutClobberingDirtySlot() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111120")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111121")
        val skinId = UUID.fromString("33333333-1111-4111-8111-111111111122")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 110.toByte()
            it[skinSpec.paramIndex] = 60.toByte()
        }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape", seedVisualParams = initialParams)
        val loadedSkinParams = initialParams.copyOf().also {
            it[skinSpec.paramIndex] = 200.toByte()
        }
        val loadedSkin = LLWearable.createDefault(WearableType.SKIN, "Loaded Skin", seedVisualParams = loadedSkinParams)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        ).onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)

        // Edit Shape so dirtySlots is non-empty, then load clean Skin wearable.
        state = state.onSliderCommitted(heightSpec, 0.85f, itemId = shapeId)
        val editedHeightByte = state.params[heightSpec.paramIndex]
        state = state.onWearableLoaded(WearableType.SKIN, loadedSkin, skinId)

        val expectedSkinByte = loadedSkin.applyToVisualParams(initialParams)[skinSpec.paramIndex]
        assertEquals(expectedSkinByte, state.baselineParams!![skinSpec.paramIndex])
        assertEquals(expectedSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(editedHeightByte, state.params[heightSpec.paramIndex])
        assertEquals(setOf(WearableType.SHAPE to shapeId), state.dirtySlots)
        assertTrue(state.canRevert)
        assertTrue(state.canCompare)
    }

    @Test
    fun replacedSingleLayerWearableWhileOtherSlotDirtyProjectsNewItemIntoParams() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111121")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111123")
        val oldSkinId = UUID.fromString("33333333-1111-4111-8111-111111111124")
        val newSkinId = UUID.fromString("33333333-1111-4111-8111-111111111125")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 115.toByte()
            it[skinSpec.paramIndex] = 75.toByte()
        }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape", seedVisualParams = initialParams)
        val oldSkin = LLWearable.createDefault(WearableType.SKIN, "Old Skin", seedVisualParams = initialParams)
        val newSkinSeed = initialParams.copyOf().also { it[skinSpec.paramIndex] = 220.toByte() }
        val newSkin = LLWearable.createDefault(WearableType.SKIN, "New Skin", seedVisualParams = newSkinSeed)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, oldSkin, oldSkinId)

        // Dirty both Shape and old Skin.
        state = state.onSliderCommitted(heightSpec, 0.80f, itemId = shapeId)
        val editedHeightByte = state.params[heightSpec.paramIndex]
        val editedOldSkin = oldSkin.withSliderNormalized(skinSpec, 0.15f)
        state = state.onWearableEdited(
            WearableType.SKIN,
            editedOldSkin,
            VisualParams.writeSlider(state.params, skinSpec, 0.15f),
            oldSkinId,
        )

        // Load a newly worn Skin item -> clears stale oldSkin dirty entry and projects newSkin into params.
        state = state.onWearableLoaded(WearableType.SKIN, newSkin, newSkinId)

        val expectedNewSkinByte = newSkin.applyToVisualParams(initialParams)[skinSpec.paramIndex]
        assertEquals(expectedNewSkinByte, state.baselineParams!![skinSpec.paramIndex])
        assertEquals(expectedNewSkinByte, state.params[skinSpec.paramIndex])
        assertEquals(editedHeightByte, state.params[heightSpec.paramIndex])
        assertEquals(setOf(WearableType.SHAPE to shapeId), state.dirtySlots)
        assertFalse(state.hasDirtyLayerInSlot(WearableType.SKIN))
        assertTrue(state.canRevert)
    }

    @Test
    fun multiLayerWearableLoadKeepsParamsUnchangedWhenSiblingLayerIsDirty() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111122")
        val shirtLayer0Id = UUID.fromString("33333333-1111-4111-8111-111111111126")
        val shirtLayer1Id = UUID.fromString("33333333-1111-4111-8111-111111111127")
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[shirtSpec.paramIndex] = 90.toByte()
        }
        val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Inner Shirt", seedVisualParams = initialParams)
        val siblingSeed = initialParams.copyOf().also { it[shirtSpec.paramIndex] = 210.toByte() }
        val baseShirt1 = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt", seedVisualParams = siblingSeed)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        ).onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id)

        // Edit layer 0 and leave it dirty.
        val editedShirt0 = baseShirt0.withSliderNormalized(shirtSpec, 0.20f)
        val editedParams = VisualParams.writeSlider(state.params, shirtSpec, 0.20f)
        state = state.onWearableEdited(WearableType.SHIRT, editedShirt0, editedParams, shirtLayer0Id)
        val dirtyShirtByte = state.params[shirtSpec.paramIndex]

        // Loading sibling layer 1 must not overwrite layer 0's unsaved preview bytes in params.
        state = state.onWearableLoaded(WearableType.SHIRT, baseShirt1, shirtLayer1Id)

        val expectedBaselineShirtByte = baseShirt1.applyToVisualParams(initialParams)[shirtSpec.paramIndex]
        assertEquals(expectedBaselineShirtByte, state.baselineParams!![shirtSpec.paramIndex])
        assertEquals(dirtyShirtByte, state.params[shirtSpec.paramIndex])
        assertEquals(setOf(WearableType.SHIRT to shirtLayer0Id), state.dirtySlots)
        assertFalse(state.canRevert)
        assertFalse(state.canCompare)
        assertFalse(state.onToggleCompareBaseline().comparingBaseline)
    }

    @Test
    fun noOpRevertWhenOnlyNonShapeSlotIsDirtyLeavesStateAndHistoryUnchanged() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111123")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111128")
        val skinId = UUID.fromString("33333333-1111-4111-8111-111111111129")
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[skinSpec.paramIndex] = 80.toByte()
        }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape", seedVisualParams = initialParams)
        val savedSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin", seedVisualParams = initialParams)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, savedSkin, skinId)

        val editedSkin = savedSkin.withSliderNormalized(skinSpec, 0.90f)
        state = state.onWearableEdited(
            WearableType.SKIN,
            editedSkin,
            VisualParams.writeSlider(state.params, skinSpec, 0.90f),
            skinId,
        )

        assertFalse(state.canRevert)
        assertFalse(state.canCompare)
        assertFalse(state.onToggleCompareBaseline().comparingBaseline)

        val afterRevert = state.onRevert()
        assertTrue(afterRevert.params.contentEquals(state.params))
        assertEquals(state.draftWearables, afterRevert.draftWearables)
        assertEquals(state.dirtySlots, afterRevert.dirtySlots)
        assertEquals(state.undoStack, afterRevert.undoStack)
        assertEquals(state.redoStack, afterRevert.redoStack)
        assertFalse(afterRevert.canRevert)
        assertFalse(afterRevert.canCompare)
        assertFalse(afterRevert.onToggleCompareBaseline().comparingBaseline)
    }

    @Test
    fun resolveSliderNormalizedFallsBackToVisualParamsWhenWearableOmitsParam() {
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val params =
            VisualParams.defaultParams().let { base ->
                VisualParams.writeSlider(base, hoverSpec, 0.78f).let { withHover ->
                    VisualParams.writeSlider(withHover, heightSpec, 0.25f)
                }
            }

        // Legacy shape wearable defines Height explicitly (0.65f) but omits Hover (11001).
        val legacyShape =
            LLWearable(
                name = "Legacy Shape",
                typeCode = WearableType.SHAPE.code,
                parameters = mapOf(
                    heightSpec.wearableParamId to VisualParams.normalizedToWearableFloat(heightSpec, 0.65f),
                ),
            )

        assertEquals(
            "Omitted Hover must fall back to VisualParams.readSlider(params, hoverSpec)",
            VisualParams.readSlider(params, hoverSpec),
            BodyShapeEditorLogic.resolveSliderNormalized(legacyShape, params, hoverSpec),
            1e-5f,
        )
        assertEquals(
            "Explicit Height in activeWearable must take precedence over params",
            0.65f,
            BodyShapeEditorLogic.resolveSliderNormalized(legacyShape, params, heightSpec),
            1e-4f,
        )
        assertEquals(
            "Null activeWearable must read from params",
            VisualParams.readSlider(params, hoverSpec),
            BodyShapeEditorLogic.resolveSliderNormalized(null, params, hoverSpec),
            1e-5f,
        )
        assertEquals(
            "Short params array must still fall back to spec.defaultNormalized",
            hoverSpec.defaultNormalized,
            BodyShapeEditorLogic.resolveSliderNormalized(legacyShape, ByteArray(0), hoverSpec),
            1e-5f,
        )
    }

    @Test
    fun resolveSliderNormalizedHandlesSparseNonShapeAndMultiLayerWearables() {
        val skinColorSpec = VisualParams.SKIN_SLIDERS.first { it.id == 110 }
        val lipglossSpec = VisualParams.SKIN_SLIDERS.first { it.id == 117 }
        val shirtSleeveSpec = VisualParams.slidersFor(WearableType.SHIRT).first()
        val shirtSecondarySpec = VisualParams.slidersFor(WearableType.SHIRT)[1]

        val params =
            VisualParams.defaultParams().let { base ->
                var out = VisualParams.writeSlider(base, skinColorSpec, 0.20f)
                out = VisualParams.writeSlider(out, lipglossSpec, 0.85f)
                out = VisualParams.writeSlider(out, shirtSleeveSpec, 0.90f)
                out = VisualParams.writeSlider(out, shirtSecondarySpec, 0.70f)
                out
            }

        // Sparse Skin wearable omits lipgloss -> falls back to params; keeps explicit skin color.
        val sparseSkin =
            LLWearable(
                name = "Sparse Skin",
                typeCode = WearableType.SKIN.code,
                parameters = mapOf(
                    skinColorSpec.wearableParamId to VisualParams.normalizedToWearableFloat(skinColorSpec, 0.45f),
                ),
            )
        assertEquals(
            0.45f,
            BodyShapeEditorLogic.resolveSliderNormalized(sparseSkin, params, skinColorSpec),
            1e-4f,
        )
        assertEquals(
            VisualParams.readSlider(params, lipglossSpec),
            BodyShapeEditorLogic.resolveSliderNormalized(sparseSkin, params, lipglossSpec),
            1e-5f,
        )

        // Multi-layer Shirt wearables: each layer's explicit param takes precedence over shared params,
        // while omitted params fall back to shared params.
        val innerShirt =
            LLWearable(
                name = "Inner Shirt",
                typeCode = WearableType.SHIRT.code,
                parameters = mapOf(
                    shirtSleeveSpec.wearableParamId to VisualParams.normalizedToWearableFloat(shirtSleeveSpec, 0.15f),
                ),
            )
        val outerShirt =
            LLWearable(
                name = "Outer Shirt",
                typeCode = WearableType.SHIRT.code,
                parameters = mapOf(
                    shirtSleeveSpec.wearableParamId to VisualParams.normalizedToWearableFloat(shirtSleeveSpec, 0.80f),
                ),
            )
        assertEquals(
            0.15f,
            BodyShapeEditorLogic.resolveSliderNormalized(innerShirt, params, shirtSleeveSpec),
            1e-4f,
        )
        assertEquals(
            0.80f,
            BodyShapeEditorLogic.resolveSliderNormalized(outerShirt, params, shirtSleeveSpec),
            1e-4f,
        )
        assertEquals(
            VisualParams.readSlider(params, shirtSecondarySpec),
            BodyShapeEditorLogic.resolveSliderNormalized(innerShirt, params, shirtSecondarySpec),
            1e-5f,
        )
    }

    @Test
    fun resolveSliderNormalizedAgreesWithBaselineAndModifiedStateForOmittedHover() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111199")
        val shapeItemId = UUID.fromString("33333333-1111-4111-8111-111111111199")
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }

        val appearanceParams = VisualParams.writeSlider(VisualParams.defaultParams(), hoverSpec, 0.82f)
        val legacyShape =
            LLWearable(
                name = "Legacy Shape Without Hover",
                typeCode = WearableType.SHAPE.code,
                parameters = mapOf(
                    heightSpec.wearableParamId to VisualParams.normalizedToWearableFloat(heightSpec, 0.60f),
                ),
            )

        var state =
            BodyShapeEditorState.initial(
                AvatarAppearanceState(avatarId = avatarId, visualParams = appearanceParams, revision = 1L),
            ).onWearableLoaded(WearableType.SHAPE, legacyShape, shapeItemId)

        val loadedWearable = state.activeWearableFor(WearableType.SHAPE, shapeItemId)
        assertNotNull(loadedWearable)
        assertFalse(
            "Unedited omitted Hover preserved in params must not report modified from baseline",
            state.isSliderModifiedFromBaseline(hoverSpec),
        )
        assertEquals(
            "AppearanceEditorTab must show the same Hover value as BodyShapeStudio/params",
            VisualParams.readSlider(state.params, hoverSpec),
            BodyShapeEditorLogic.resolveSliderNormalized(loadedWearable, state.params, hoverSpec),
            1e-5f,
        )

        // Editing Hover updates both activeWearable and params, marking it modified from baseline.
        state = state.onSliderCommitted(hoverSpec, 0.30f, shapeItemId)
        assertTrue(state.isSliderModifiedFromBaseline(hoverSpec))
        assertEquals(
            0.30f,
            BodyShapeEditorLogic.resolveSliderNormalized(
                state.activeWearableFor(WearableType.SHAPE, shapeItemId),
                state.params,
                hoverSpec,
            ),
            0.01f,
        )

        // Resetting Hover to baseline restores the preserved 0.82f baseline value.
        state = state.onResetSliderToBaseline(hoverSpec, shapeItemId)
        assertFalse(state.isSliderModifiedFromBaseline(hoverSpec))
        assertEquals(
            VisualParams.readSlider(state.params, hoverSpec),
            BodyShapeEditorLogic.resolveSliderNormalized(
                state.activeWearableFor(WearableType.SHAPE, shapeItemId),
                state.params,
                hoverSpec,
            ),
            0.01f,
        )
    }

    @Test
    fun slotByteHelpersCoverUncuratedWireIndicesAcrossSaveDiscardRestoreResetAndLoad() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111201")
        val skinItemId = UUID.fromString("33333333-1111-4111-8111-111111111201")
        val socksItemId = UUID.fromString("33333333-1111-4111-8111-111111111202")

        val socksParamId = 617
        val socksIdx = VisualParams.wireIndexForParamId(socksParamId)
        val curatedSkinSpec = VisualParams.SKIN_SLIDERS.first { it.id == 110 }
        val curatedSkinIndices = VisualParams.slidersFor(WearableType.SKIN).map { it.paramIndex }.toSet()
        val uncuratedSkinIdx = (VisualParams.wireIndicesFor(WearableType.SKIN) - curatedSkinIndices).first()

        assertEquals(4, BodyShapeEditorState.paramIndicesFor(WearableType.SOCKS).size)
        assertTrue(socksIdx in BodyShapeEditorState.paramIndicesFor(WearableType.SOCKS))
        assertEquals(25, BodyShapeEditorState.paramIndicesFor(WearableType.SKIN).size)
        assertTrue(uncuratedSkinIdx in BodyShapeEditorState.paramIndicesFor(WearableType.SKIN))

        val baseline = VisualParams.defaultParams().also {
            it[socksIdx] = 50.toByte()
            it[uncuratedSkinIdx] = 60.toByte()
            it[curatedSkinSpec.paramIndex] = 70.toByte()
        }
        val initial = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseline, revision = 1L),
        )

        // 1. onWearableDiscarded restores uncurated bytes for SOCKS and SKIN back to baseline.
        val editedSocksParams = initial.params.copyOf().also { it[socksIdx] = 220.toByte() }
        val dirtySocks = initial.onWearableEdited(
            slot = WearableType.SOCKS,
            nextWearable = LLWearable(name = "Edited Socks", typeCode = WearableType.SOCKS.code),
            nextParams = editedSocksParams,
            itemId = socksItemId,
        )
        assertEquals(220, dirtySocks.params[socksIdx].toInt() and 0xFF)
        val discardedSocks = dirtySocks.onWearableDiscarded(WearableType.SOCKS, socksItemId)
        assertEquals(
            "onWearableDiscarded must restore uncurated SOCKS wire byte to baseline",
            50,
            discardedSocks.params[socksIdx].toInt() and 0xFF,
        )
        assertFalse(discardedSocks.dirty)

        // 2. onWearableSaved copies uncurated wire indices from params into baselineParams.
        val savedSocks = dirtySocks.onWearableSaved(
            slot = WearableType.SOCKS,
            savedWearable = null,
            itemId = socksItemId,
        )
        assertEquals(
            "onWearableSaved must copy uncurated SOCKS wire byte into baselineParams",
            220,
            savedSocks.baselineParams!![socksIdx].toInt() and 0xFF,
        )
        assertFalse(savedSocks.dirty)

        // 3. restoreSlotSnapshot restores uncurated wire indices from previousParams.
        val previousSnapshotParams = initial.params.copyOf().also { it[socksIdx] = 145.toByte() }
        val restoredSnapshot = dirtySocks.restoreSlotSnapshot(
            slot = WearableType.SOCKS,
            previousWearable = LLWearable(name = "Prev Socks", typeCode = WearableType.SOCKS.code),
            previousParams = previousSnapshotParams,
            wasSlotDirty = true,
            itemId = socksItemId,
        )
        assertEquals(
            "restoreSlotSnapshot must restore uncurated SOCKS wire byte from previousParams",
            145,
            restoredSnapshot.params[socksIdx].toInt() and 0xFF,
        )
        assertTrue(restoredSnapshot.isSlotDirty(WearableType.SOCKS, socksItemId))

        // 4. onResetSliderToBaseline keeps SKIN dirty while an uncurated SKIN wire byte still differs from baseline.
        val editedSkinParams = initial.params.copyOf().also {
            it[curatedSkinSpec.paramIndex] = 200.toByte()
            it[uncuratedSkinIdx] = 215.toByte()
        }
        val dirtySkin = initial.onWearableEdited(
            slot = WearableType.SKIN,
            nextWearable = LLWearable(name = "Edited Skin", typeCode = WearableType.SKIN.code),
            nextParams = editedSkinParams,
            itemId = skinItemId,
        )
        val afterResetCurated = dirtySkin.onResetSliderToBaseline(curatedSkinSpec, skinItemId)
        assertEquals(70, afterResetCurated.params[curatedSkinSpec.paramIndex].toInt() and 0xFF)
        assertEquals(215, afterResetCurated.params[uncuratedSkinIdx].toInt() and 0xFF)
        assertTrue(
            "Resetting curated slider must keep SKIN dirty while uncurated SKIN byte still differs from baseline",
            afterResetCurated.isSlotDirty(WearableType.SKIN, skinItemId),
        )

        // 5. onWearableLoaded reconstructs a missing dirty draft with uncurated wire edits from params.
        val dirtySocksWithoutDraft = initial.onWearableEdited(
            slot = WearableType.SOCKS,
            nextWearable = null,
            nextParams = editedSocksParams,
            itemId = socksItemId,
        )
        val loadedSocks = LLWearable(
            name = "Loaded Socks",
            typeCode = WearableType.SOCKS.code,
            parameters = mapOf(socksParamId to 0.20f),
        )
        val afterSocksLoad = dirtySocksWithoutDraft.onWearableLoaded(
            slot = WearableType.SOCKS,
            wearable = loadedSocks,
            itemId = socksItemId,
        )
        val reconstructedDraft = afterSocksLoad.draftWearables[WearableType.SOCKS to socksItemId]
        assertNotNull(reconstructedDraft)
        assertEquals(
            "onWearableLoaded must preserve uncurated SOCKS wire edit when reconstructing missing dirty draft",
            220f / 255f,
            reconstructedDraft!!.parameters[socksParamId]!!,
            1e-4f,
        )
    }

    @Test
    fun compareBaselineSwapsOnlyShapeBytesAndPreservesUnsavedNonShapePreviews() {
        val avatarId = UUID.fromString("22222222-1111-4111-8111-111111111131")
        val shapeId = UUID.fromString("33333333-1111-4111-8111-111111111131")
        val skinId = UUID.fromString("33333333-1111-4111-8111-111111111132")
        val shirtId = UUID.fromString("33333333-1111-4111-8111-111111111133")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 110.toByte()
            it[skinSpec.paramIndex] = 75.toByte()
            it[shirtSpec.paramIndex] = 90.toByte()
        }
        val savedShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape", seedVisualParams = initialParams)
        val savedSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin", seedVisualParams = initialParams)
        val savedShirt = LLWearable.createDefault(WearableType.SHIRT, "Base Shirt", seedVisualParams = initialParams)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, savedShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, savedSkin, skinId)
            .onWearableLoaded(WearableType.SHIRT, savedShirt, shirtId)

        val baselineHeightByte = state.baselineParams!![heightSpec.paramIndex]

        // 1. Edit only SKIN and SHIRT: Compare must stay disabled and toggles must be no-ops.
        val editedSkin = savedSkin.withSliderNormalized(skinSpec, 0.90f)
        state = state.onWearableEdited(
            WearableType.SKIN,
            editedSkin,
            VisualParams.writeSlider(state.params, skinSpec, 0.90f),
            skinId,
        )
        val editedShirt = savedShirt.withSliderNormalized(shirtSpec, 0.15f)
        state = state.onWearableEdited(
            WearableType.SHIRT,
            editedShirt,
            VisualParams.writeSlider(state.params, shirtSpec, 0.15f),
            shirtId,
        )
        val editedSkinByte = state.params[skinSpec.paramIndex]
        val editedShirtByte = state.params[shirtSpec.paramIndex]
        assertFalse(state.canCompare)
        assertFalse(state.onToggleCompareBaseline().comparingBaseline)
        assertFalse(state.setComparingBaseline(true).comparingBaseline)

        // 2. Edit SHAPE as well: Compare activates and swaps ONLY SHAPE bytes in previewParams.
        state = state.onSliderCommitted(heightSpec, 0.85f, itemId = shapeId)
        val editedHeightByte = state.params[heightSpec.paramIndex]
        assertTrue(state.canCompare)

        val toggledOn = state.onToggleCompareBaseline()
        assertTrue(toggledOn.comparingBaseline)
        assertEquals(baselineHeightByte, toggledOn.previewParams[heightSpec.paramIndex])
        assertEquals(editedSkinByte, toggledOn.previewParams[skinSpec.paramIndex])
        assertEquals(editedShirtByte, toggledOn.previewParams[shirtSpec.paramIndex])

        val toggledOff = toggledOn.onToggleCompareBaseline()
        assertFalse(toggledOff.comparingBaseline)
        assertEquals(editedHeightByte, toggledOff.previewParams[heightSpec.paramIndex])
        assertEquals(editedSkinByte, toggledOff.previewParams[skinSpec.paramIndex])
        assertEquals(editedShirtByte, toggledOff.previewParams[shirtSpec.paramIndex])

        // 3. Explicit setComparingBaseline(true/false) matches the same shape-scoped behavior.
        val explicitOn = toggledOff.setComparingBaseline(true)
        assertTrue(explicitOn.comparingBaseline)
        assertEquals(baselineHeightByte, explicitOn.previewParams[heightSpec.paramIndex])
        assertEquals(editedSkinByte, explicitOn.previewParams[skinSpec.paramIndex])
        assertEquals(editedShirtByte, explicitOn.previewParams[shirtSpec.paramIndex])

        val explicitOff = explicitOn.setComparingBaseline(false)
        assertFalse(explicitOff.comparingBaseline)
        assertEquals(editedHeightByte, explicitOff.previewParams[heightSpec.paramIndex])
        assertEquals(editedSkinByte, explicitOff.previewParams[skinSpec.paramIndex])
        assertEquals(editedShirtByte, explicitOff.previewParams[shirtSpec.paramIndex])
    }

    @Test
    fun compareBaselinePadsShortParamArraysAndAllowsUnconditionalDeactivation() {
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val shortLen = maxOf(heightSpec.paramIndex, skinSpec.paramIndex) + 1
        assertTrue(shortLen < VisualParams.STANDARD_PARAM_COUNT)

        val shortBaseline = ByteArray(shortLen) { 128.toByte() }.also {
            it[heightSpec.paramIndex] = 95.toByte()
            it[skinSpec.paramIndex] = 60.toByte()
        }
        val shortParams = shortBaseline.copyOf().also {
            it[heightSpec.paramIndex] = 210.toByte()
            it[skinSpec.paramIndex] = 190.toByte()
        }

        val comparingShort = BodyShapeEditorState(
            hydrated = true,
            baselineParams = shortBaseline,
            params = shortParams,
            comparingBaseline = true,
        )
        val preview = comparingShort.previewParams
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, preview.size)
        assertEquals(95.toByte(), preview[heightSpec.paramIndex])
        assertEquals(190.toByte(), preview[skinSpec.paramIndex])

        // Even if comparingBaseline is true when shape bytes match baseline, canCompare stays true
        // and both setComparingBaseline(false) and onToggleCompareBaseline() can turn it off.
        val stuckComparing = BodyShapeEditorState(
            hydrated = true,
            baselineParams = shortBaseline,
            params = shortBaseline.copyOf(),
            comparingBaseline = true,
        )
        assertTrue(stuckComparing.canCompare)
        assertFalse(stuckComparing.setComparingBaseline(false).comparingBaseline)
        assertFalse(stuckComparing.onToggleCompareBaseline().comparingBaseline)
    }

    @Test
    fun sliderResetPreservesUnsavedBodypartTextureEditsAndProtectsDraftOnAppearanceUpdate() {
        val avatarId = UUID.fromString("44444444-1111-4111-8111-111111111101")
        val cases = listOf(
            Triple(
                WearableType.SKIN,
                AvatarTextureSlots.UPPER_BODYPAINT,
                UUID.fromString("44444444-2222-4222-8222-111111111101"),
            ),
            Triple(
                WearableType.HAIR,
                AvatarTextureSlots.HAIR,
                UUID.fromString("44444444-2222-4222-8222-111111111102"),
            ),
            Triple(
                WearableType.EYES,
                AvatarTextureSlots.EYES_IRIS,
                UUID.fromString("44444444-2222-4222-8222-111111111103"),
            ),
        )

        for ((index, entry) in cases.withIndex()) {
            val (slot, teIndex, itemId) = entry
            val sliderSpec = VisualParams.slidersFor(slot).first { it.paramIndex >= 0 }
            val initialParams = VisualParams.defaultParams().also {
                it[sliderSpec.paramIndex] = 80.toByte()
            }
            val originalTexId = UUID(0x5000L, index.toLong() + 1L)
            val editedTexId = UUID(0x6000L, index.toLong() + 1L)
            val savedWearable = LLWearable.createDefault(slot, "Base ${slot.name}", seedVisualParams = initialParams)
                .withTexture(teIndex, originalTexId)

            var state = BodyShapeEditorState.initial(
                AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
            ).onWearableLoaded(slot, savedWearable, itemId)

            // 1. Edit a texture on the bodypart wearable.
            val textureEditedWearable = savedWearable.withTexture(teIndex, editedTexId)
            state = state.onWearableEdited(slot, textureEditedWearable, state.params, itemId)
            assertTrue("Texture edit must mark $slot dirty", state.isSlotDirty(slot, itemId))

            // 2. Edit a slider on the same bodypart wearable, then reset that slider back to baseline.
            val afterSlider = state.onSliderChanged(sliderSpec, 0.90f, itemId)
            assertTrue(afterSlider.params[sliderSpec.paramIndex] != initialParams[sliderSpec.paramIndex])

            val afterReset = afterSlider.onResetSliderToBaseline(sliderSpec, itemId)
            assertEquals(
                "Resetting slider must restore baseline visual param byte for $slot",
                initialParams[sliderSpec.paramIndex],
                afterReset.params[sliderSpec.paramIndex],
            )
            assertTrue(
                "Resetting slider must keep $slot in dirtySlots while texture edit is unsaved",
                afterReset.isSlotDirty(slot, itemId),
            )
            assertTrue("Overall dirty flag must stay true for unsaved $slot texture edit", afterReset.dirty)
            assertEquals(
                "Unsaved texture edit must remain in draftWearables for $slot",
                editedTexId,
                afterReset.draftWearables[slot to itemId]?.textures?.get(teIndex),
            )

            // 3. Incoming appearance revision must not overwrite or evict the dirty bodypart draft.
            val incomingParams = initialParams.copyOf().also {
                it[sliderSpec.paramIndex] = 200.toByte()
            }
            val afterAppearanceUpdate = afterReset.onAppearanceUpdate(
                AvatarAppearanceState(avatarId = avatarId, visualParams = incomingParams, revision = 2L),
            )
            assertTrue(
                "Incoming appearance update must keep $slot dirty",
                afterAppearanceUpdate.isSlotDirty(slot, itemId),
            )
            assertEquals(
                "Incoming appearance update must preserve unsaved $slot texture edit",
                editedTexId,
                afterAppearanceUpdate.draftWearables[slot to itemId]?.textures?.get(teIndex),
            )
        }
    }

    @Test
    fun sliderResetClearsDirtyForNonStackableSliderOnlyEditsWithUnquantizedOrOmittedSavedParams() {
        val avatarId = UUID.fromString("55555555-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("55555555-2222-4222-8222-111111111101")
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val initialParams = VisualParams.defaultParams().also {
            it[skinSpec.paramIndex] = 128.toByte()
        }

        // Case 1: Saved wearable stores an exact float that differs slightly from the 8-bit quantized baseline byte.
        val exactUnquantizedFloat = VisualParams.normalizedToWearableFloat(skinSpec, 0.501234f)
        val savedWithExactFloat = LLWearable.createDefault(
            WearableType.SKIN,
            "Exact Float Skin",
            seedVisualParams = initialParams,
        ).withParameter(skinSpec.wearableParamId, exactUnquantizedFloat)

        val state1 = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SKIN, savedWithExactFloat, skinItemId)
            .onSliderChanged(skinSpec, 0.90f, skinItemId)
            .onResetSliderToBaseline(skinSpec, skinItemId)

        assertFalse("Slider-only reset must clear SKIN dirty flag", state1.isSlotDirty(WearableType.SKIN, skinItemId))
        assertFalse("Overall dirty flag must clear after slider-only reset", state1.dirty)
        assertEquals(
            "Exact saved float must be restored instead of quantized baseline float",
            exactUnquantizedFloat,
            state1.draftWearables[WearableType.SKIN to skinItemId]?.parameters?.get(skinSpec.wearableParamId),
        )

        // Case 2: Saved wearable omits the slider's parameter key completely.
        val baseSkin = LLWearable.createDefault(
            WearableType.SKIN,
            "Omitted Param Skin",
            seedVisualParams = initialParams,
        )
        val savedWithoutParam = baseSkin.copy(parameters = baseSkin.parameters - skinSpec.wearableParamId)
        assertFalse(skinSpec.wearableParamId in savedWithoutParam.parameters)

        val state2 = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SKIN, savedWithoutParam, skinItemId)
            .onSliderChanged(skinSpec, 0.90f, skinItemId)
            .onResetSliderToBaseline(skinSpec, skinItemId)

        assertFalse("Slider-only reset must clear dirty flag when saved wearable omitted key", state2.isSlotDirty(WearableType.SKIN, skinItemId))
        assertFalse("Overall dirty flag must clear when saved wearable omitted key", state2.dirty)
        assertFalse(
            "Omitted parameter key must be removed on reset to match saved wearable",
            skinSpec.wearableParamId in (state2.draftWearables[WearableType.SKIN to skinItemId]?.parameters ?: emptyMap()),
        )
    }
}

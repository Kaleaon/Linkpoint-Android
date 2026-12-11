package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BodyShapeEditorTest {
    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    @Test
    fun categoryChipFilteringCoversAll11CategoriesWithNonEmptySliders() {
        val expected =
            listOf(
                "Body",
                "Torso",
                "Legs",
                "Arms",
                "Head",
                "Eyes",
                "Ears",
                "Nose",
                "Mouth",
                "Chin",
                "Extremities",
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
                listOf("Head Size", "Neck Length", "Neck Thickness", "Egg Head", "Head Stretch", "Face Shear"),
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
        assertTrue(BodyShapeEditorLogic.shouldHighlightSaveAs(canModifyWornShape = false, hasUnsavedChanges = true))
    }

    @Test
    fun saveAsNameDefaultsAndValidationHandleBlankAndLongNames() {
        assertEquals("Classic Female Shape Copy", BodyShapeEditorLogic.defaultSaveAsName("Classic Female Shape"))
        assertEquals("Custom Shape", BodyShapeEditorLogic.defaultSaveAsName(null))
        assertEquals("Custom Shape", BodyShapeEditorLogic.defaultSaveAsName("   "))

        assertNull(BodyShapeEditorLogic.sanitizeSaveAsName("   "))
        assertEquals("My Shape", BodyShapeEditorLogic.sanitizeSaveAsName("  My Shape  "))
        val longName = "A".repeat(100)
        assertEquals(63, BodyShapeEditorLogic.sanitizeSaveAsName(longName)!!.length)
    }

    @Test
    fun unsavedChangesPromptTriggersOnlyWhenLeavingBodyShapeTabWhileDirty() {
        assertTrue(
            BodyShapeEditorLogic.shouldPromptOnTabSwitch(
                currentTab = 2,
                targetTab = 0,
                bodyShapeTabIndex = 2,
                hasUnsavedChanges = true,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.shouldPromptOnTabSwitch(
                currentTab = 2,
                targetTab = 2,
                bodyShapeTabIndex = 2,
                hasUnsavedChanges = true,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.shouldPromptOnTabSwitch(
                currentTab = 2,
                targetTab = 1,
                bodyShapeTabIndex = 2,
                hasUnsavedChanges = false,
            ),
        )
        assertFalse(
            BodyShapeEditorLogic.shouldPromptOnTabSwitch(
                currentTab = 0,
                targetTab = 2,
                bodyShapeTabIndex = 2,
                hasUnsavedChanges = true,
            ),
        )
    }

    @Test
    fun outfitsAppearanceScreenWiresSaveSaveAsCategoryChipsAndUnsavedDialogs() {
        val screenSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt").readText()
        assertTrue(screenSrc.contains("shape_save_button"))
        assertTrue(screenSrc.contains("shape_save_as_button"))
        assertTrue(screenSrc.contains("shape_reset_defaults"))
        assertTrue(screenSrc.contains("shape_category_row"))
        assertTrue(screenSrc.contains("shape_cat_chip_"))
        assertTrue(screenSrc.contains("shape_save_as_input"))
        assertTrue(screenSrc.contains("shape_save_as_confirm"))
        assertTrue(screenSrc.contains("shape_unsaved_save"))
        assertTrue(screenSrc.contains("shape_unsaved_save_as"))
        assertTrue(screenSrc.contains("shape_unsaved_discard"))
        assertTrue(screenSrc.contains("shape_unsaved_cancel"))
        assertTrue(screenSrc.contains("saveWornShape("))
        assertTrue(screenSrc.contains("saveWornShapeAs("))

        val stringsXml = resolveAppFile("src/main/res/values/strings_settings.xml").readText()
        assertNotNull(stringsXml)
        assertTrue(stringsXml.contains("settings_outfits_appearance_live_shape_morphs"))
        assertTrue(stringsXml.contains("settings_outfits_appearance_wearing_shape_unsaved"))
        assertTrue(stringsXml.contains("settings_outfits_appearance_shape_save_as_title"))
        assertTrue(stringsXml.contains("settings_outfits_appearance_shape_unsaved_title"))
        assertTrue(stringsXml.contains("settings_outfits_appearance_shape_rlva_blocked"))
    }
}

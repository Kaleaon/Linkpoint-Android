package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AppearanceEditorsDeclutterLogicTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun defaultExpandedAndCollapsedSectionsMatchContract() {
        assertTrue(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = "category_Body",
                isActiveCategory = true,
            ),
        )
        assertFalse(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = "category_Head",
                isActiveCategory = false,
            ),
        )
        assertTrue(AppearanceEditorsDeclutterLogic.isOutfitsWornGroupDefaultExpanded("body"))
        assertTrue(AppearanceEditorsDeclutterLogic.isOutfitsWornGroupDefaultExpanded("clothing"))
        assertFalse(AppearanceEditorsDeclutterLogic.isOutfitsWornGroupDefaultExpanded("attachments"))

        for (collapsedId in AppearanceEditorsDeclutterLogic.DEFAULT_COLLAPSED_SECTIONS) {
            assertFalse(
                "Expected $collapsedId to default collapsed",
                AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(sectionId = collapsedId),
            )
        }
    }

    @Test
    fun hoverHeightCollapsesAtZeroAndExpandsWhenNonZero() {
        assertFalse(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = AppearanceEditorsDeclutterLogic.SECTION_HOVER_HEIGHT,
                hoverHeightMeters = 0f,
            ),
        )
        assertFalse(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = AppearanceEditorsDeclutterLogic.SECTION_HOVER_HEIGHT,
                hoverHeightMeters = 0.003f,
            ),
        )
        assertTrue(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = AppearanceEditorsDeclutterLogic.SECTION_HOVER_HEIGHT,
                hoverHeightMeters = 0.05f,
            ),
        )
        assertTrue(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = AppearanceEditorsDeclutterLogic.SECTION_HOVER_HEIGHT,
                hoverHeightMeters = -0.10f,
            ),
        )
    }

    @Test
    fun searchAutoExpandsMatchingSectionsAndManualToggleOverridesSearch() {
        val sectionId = AppearanceEditorsDeclutterLogic.SECTION_WEARABLE_TINT
        assertTrue(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = sectionId,
                hasMatchingSearchResults = true,
                searchQuery = "tint",
            ),
        )
        assertFalse(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = sectionId,
                hasMatchingSearchResults = false,
                searchQuery = "tint",
            ),
        )
        assertFalse(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = sectionId,
                hasMatchingSearchResults = true,
                searchQuery = "tint",
                manualOverrides = mapOf(sectionId to false),
            ),
        )
        assertTrue(
            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = sectionId,
                hasMatchingSearchResults = false,
                searchQuery = "tint",
                manualOverrides = mapOf(sectionId to true),
            ),
        )
    }

    @Test
    fun headerAndInspectorActionListsMatchCanonicalOrder() {
        val bodyShape = AppearanceEditorsDeclutterLogic.bodyShapeHeaderActions()
        assertEquals(
            listOf("undo", "redo", "compare", "syncToGrid", "revert", "overflowMenu"),
            bodyShape.primary,
        )
        assertEquals(
            listOf("poseStand", "resetNeutral", "saveAsNew", "exportXml", "importXml"),
            bodyShape.overflow,
        )

        val inspector = AppearanceEditorsDeclutterLogic.outfitsInspectorActions()
        assertEquals(
            listOf("primaryAction", "overflowMenu"),
            inspector.primary,
        )
        assertEquals(
            listOf("addToLook", "pin", "remove", "findOriginal", "takeOff", "detach", "rebake"),
            inspector.overflow,
        )
    }
}

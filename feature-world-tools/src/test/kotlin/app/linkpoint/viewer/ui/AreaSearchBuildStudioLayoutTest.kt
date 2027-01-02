package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AreaSearchBuildStudioLayoutTest {
    @Test
    fun areaSearchBuildStudioUsesContentReaderArchetype() {
        assertEquals(AdaptiveSheetArchetype.CONTENT_READER, AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE)
    }

    @Test
    fun tablet840dpResolvesSingleColumn480dpTrailingSideSheet() {
        val spec = resolveAdaptiveSheetSpec(
            windowWidthDp = 840.dp,
            archetype = AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, spec.presentation)
        assertEquals(480.dp, spec.maxWidth)
        assertFalse(spec.twoColumn)
    }

    @Test
    fun desktop1280dpResolvesSingleColumn560dpCenteredModal() {
        val spec = resolveAdaptiveSheetSpec(
            windowWidthDp = 1280.dp,
            archetype = AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE,
        )
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, spec.presentation)
        assertEquals(560.dp, spec.maxWidth)
        assertFalse(spec.twoColumn)
    }
}

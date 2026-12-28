package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AreaSearchBuildStudioLayoutTest {
    @Test
    fun twoColumnStudioSpecUsesFullWidthTwoColumnWorkspace() {
        assertEquals(1.0f, areaSearchBuildStudioWidthFraction(twoColumn = true), 0.0f)
        assertTrue(areaSearchBuildStudioUsesTwoColumnWorkspace(twoColumn = true))
    }

    @Test
    fun singleColumnSpecKeepsFullWidthSingleColumnWorkspace() {
        assertEquals(1.0f, areaSearchBuildStudioWidthFraction(twoColumn = false), 0.0f)
        assertFalse(areaSearchBuildStudioUsesTwoColumnWorkspace(twoColumn = false))
    }
}

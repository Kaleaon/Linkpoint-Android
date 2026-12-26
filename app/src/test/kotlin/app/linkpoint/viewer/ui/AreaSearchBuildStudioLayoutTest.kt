package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AreaSearchBuildStudioLayoutTest {
    @Test
    fun twoColumnStudioSpecCapsBuildStudioWidth() {
        assertEquals(0.75f, areaSearchBuildStudioWidthFraction(twoColumn = true), 0.0f)
    }

    @Test
    fun singleColumnSpecKeepsFullBuildStudioWidth() {
        assertEquals(1.0f, areaSearchBuildStudioWidthFraction(twoColumn = false), 0.0f)
    }
}

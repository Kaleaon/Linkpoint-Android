package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutinesStudioLayoutTest {
    @Test
    fun twoColumnStudioSpecCapsFormWidth() {
        assertEquals(0.75f, routinesStudioFormWidthFraction(twoColumn = true), 0.0f)
    }

    @Test
    fun singleColumnSpecKeepsFullFormWidth() {
        assertEquals(1.0f, routinesStudioFormWidthFraction(twoColumn = false), 0.0f)
    }
}

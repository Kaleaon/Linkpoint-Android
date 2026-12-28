package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutinesStudioLayoutTest {
    @Test
    fun twoColumnStudioSpecUsesFullWidthTwoColumnWorkspace() {
        assertEquals(1.0f, routinesStudioFormWidthFraction(twoColumn = true), 0.0f)
        assertTrue(routinesStudioUsesTwoColumnWorkspace(twoColumn = true))
    }

    @Test
    fun singleColumnSpecKeepsFullWidthSingleColumnWorkspace() {
        assertEquals(1.0f, routinesStudioFormWidthFraction(twoColumn = false), 0.0f)
        assertFalse(routinesStudioUsesTwoColumnWorkspace(twoColumn = false))
    }
}

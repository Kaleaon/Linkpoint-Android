package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SharedMediaCanvasLayoutTest {
    @Test
    fun twoColumnStudioSpecCapsCanvasWidth() {
        assertEquals(0.75f, sharedMediaCanvasWidthFraction(twoColumn = true), 0.0f)
    }

    @Test
    fun singleColumnSpecKeepsFullCanvasWidth() {
        assertEquals(1.0f, sharedMediaCanvasWidthFraction(twoColumn = false), 0.0f)
    }
}

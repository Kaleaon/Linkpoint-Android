package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonaStudioLayoutTest {
    @Test
    fun twoColumnStudioSpecRendersTwoPersonaColumns() {
        assertEquals(2, personaStudioColumnCount(twoColumn = true))
    }

    @Test
    fun singleColumnSpecKeepsOnePersonaColumn() {
        assertEquals(1, personaStudioColumnCount(twoColumn = false))
    }
}

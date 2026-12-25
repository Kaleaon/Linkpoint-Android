package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkManagerLayoutTest {
    @Test
    fun twoColumnStudioSpecRendersTwoLinkColumns() {
        assertEquals(2, linkManagerColumnCount(twoColumn = true))
    }

    @Test
    fun singleColumnSpecKeepsOneLinkColumn() {
        assertEquals(1, linkManagerColumnCount(twoColumn = false))
    }
}

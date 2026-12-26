package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

    @Test
    fun desktopTwoColumnFormCapsToPressLookMeasure() {
        assertEquals(
            520.dp,
            personaStudioFormMaxWidth(
                maxWidth = 860.dp,
                twoColumn = true,
                lookMeasure = 520.dp,
            ),
        )
    }

    @Test
    fun tabletTwoColumnFormUsesSmallerStudioFractionWhenBelowLookMeasure() {
        assertEquals(
            510.dp,
            personaStudioFormMaxWidth(
                maxWidth = 680.dp,
                twoColumn = true,
                lookMeasure = 520.dp,
            ),
        )
    }

    @Test
    fun wideTwoColumnFormCapsToStudioFractionWhenLookMeasureIsNull() {
        assertEquals(
            645.dp,
            personaStudioFormMaxWidth(
                maxWidth = 860.dp,
                twoColumn = true,
                lookMeasure = null,
            ),
        )
    }

    @Test
    fun compactPhoneFormAvoidsMultiplyingUnspecifiedMaxWidth() {
        assertEquals(
            520.dp,
            personaStudioFormMaxWidth(
                maxWidth = Dp.Unspecified,
                twoColumn = false,
                lookMeasure = 520.dp,
            ),
        )
        assertEquals(
            Dp.Unspecified,
            personaStudioFormMaxWidth(
                maxWidth = Dp.Unspecified,
                twoColumn = false,
                lookMeasure = null,
            ),
        )
    }
}

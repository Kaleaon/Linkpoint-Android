package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class BuildStudioScriptRecompileLogHeightTest {
    @Test
    fun logHeightUsesActualWindowSizeAndDensity() {
        assertEquals(160.dp, recompileLogMaxHeight(479, Density(1f)))
        assertEquals(320.dp, recompileLogMaxHeight(480, Density(1f)))
        assertEquals(160.dp, recompileLogMaxHeight(959, Density(2f)))
        assertEquals(320.dp, recompileLogMaxHeight(960, Density(2f)))
        assertEquals(160.dp, recompileLogMaxHeight(720, Density(2f)))
        assertEquals(320.dp, recompileLogMaxHeight(720, Density(1f)))
    }
}

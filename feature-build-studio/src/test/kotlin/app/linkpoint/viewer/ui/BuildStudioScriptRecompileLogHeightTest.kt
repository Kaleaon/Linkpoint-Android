package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class BuildStudioScriptRecompileLogHeightTest {
    @Test
    fun logHeightUsesActualWindowDpThreshold() {
        assertEquals(160.dp, recompileLogMaxHeight(479.dp))
        assertEquals(320.dp, recompileLogMaxHeight(480.dp))
        with(Density(2f)) {
            assertEquals(160.dp, recompileLogMaxHeight(959.toDp()))
            assertEquals(320.dp, recompileLogMaxHeight(960.toDp()))
            assertEquals(160.dp, recompileLogMaxHeight(720.toDp()))
        }
        with(Density(1f)) {
            assertEquals(320.dp, recompileLogMaxHeight(720.toDp()))
        }
    }
}

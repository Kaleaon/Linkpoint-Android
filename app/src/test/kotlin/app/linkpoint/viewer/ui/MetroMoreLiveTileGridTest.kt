package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class MetroMoreLiveTileGridTest {

    @Test
    fun metroMoreTileColumnsScaleAcrossPhoneMediumAndTabletBreakpoints() {
        assertEquals(2, metroMoreTileColumnsForWidth(0.dp))
        assertEquals(2, metroMoreTileColumnsForWidth(360.dp))
        assertEquals(2, metroMoreTileColumnsForWidth(411.dp))
        assertEquals(2, metroMoreTileColumnsForWidth(599.dp))

        assertEquals(3, metroMoreTileColumnsForWidth(600.dp))
        assertEquals(3, metroMoreTileColumnsForWidth(720.dp))
        assertEquals(3, metroMoreTileColumnsForWidth(839.dp))

        assertEquals(4, metroMoreTileColumnsForWidth(840.dp))
        assertEquals(4, metroMoreTileColumnsForWidth(1024.dp))
        assertEquals(4, metroMoreTileColumnsForWidth(1120.dp))
    }
}

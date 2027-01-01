package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlacesLocationPrivacyPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun canSaveLandmarkHereBlocksWhenLocationHidden() {
        assertTrue(PlacesUiLogic.canSaveLandmarkHere(isConnected = true, regionName = "Ahern", hideLocation = false))
        assertFalse(PlacesUiLogic.canSaveLandmarkHere(isConnected = true, regionName = "Ahern", hideLocation = true))
        assertFalse(PlacesUiLogic.canSaveLandmarkHere(isConnected = false, regionName = "Ahern", hideLocation = false))
        assertFalse(PlacesUiLogic.canSaveLandmarkHere(isConnected = true, regionName = "  ", hideLocation = false))
        assertFalse(PlacesUiLogic.canSaveLandmarkHere(isConnected = true, regionName = null, hideLocation = false))
    }

    @Test
    fun canShareCurrentLocationQrBlocksWhenLocationHiddenOrRegionBlank() {
        assertTrue(PlacesUiLogic.canShareCurrentLocationQr(regionName = "Ahern", hideLocation = false))
        assertFalse(PlacesUiLogic.canShareCurrentLocationQr(regionName = "Ahern", hideLocation = true))
        assertFalse(PlacesUiLogic.canShareCurrentLocationQr(regionName = "   ", hideLocation = false))
        assertFalse(PlacesUiLogic.canShareCurrentLocationQr(regionName = null, hideLocation = false))
    }

    @Test
    fun formatCurrentLocationLabelRedactsRegionAndCoordinatesWhenHidden() {
        assertEquals(
            "Ahern (128, 64, 30)",
            PlacesUiLogic.formatCurrentLocationLabel(
                regionName = "Ahern",
                x = 128,
                y = 64,
                z = 30,
                hideLocation = false,
                hiddenLabel = "Location Hidden",
            ),
        )
        assertEquals(
            "Ahern",
            PlacesUiLogic.formatCurrentLocationLabel(
                regionName = "Ahern",
                x = null,
                y = null,
                z = null,
                hideLocation = false,
                hiddenLabel = "Location Hidden",
            ),
        )
        assertEquals(
            "Location Hidden",
            PlacesUiLogic.formatCurrentLocationLabel(
                regionName = "Ahern",
                x = 128,
                y = 64,
                z = 30,
                hideLocation = true,
                hiddenLabel = "Location Hidden",
            ),
        )
        assertNull(
            PlacesUiLogic.formatCurrentLocationLabel(
                regionName = "  ",
                x = 128,
                y = 64,
                z = 30,
                hideLocation = true,
                hiddenLabel = "Location Hidden",
            ),
        )
    }
}

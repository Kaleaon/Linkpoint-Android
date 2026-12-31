package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AeroGlossHostPropagationComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun allGlossedContainerHostsProvideLocalAeroGlossHostInFrutigerAeroMode() {
        var rootInAeroHost = true
        var surfaceInAeroHost = false
        var untreatedSurfaceInAeroHost = true
        var cardInAeroHost = false
        var clickableSurfaceInAeroHost = false
        var viewportOverlayInAeroHost = false
        var dockedSheetInAeroHost = false
        var toolPanelInAeroHost = false
        var hudSurfaceInAeroHost = false
        var tabRowInAeroHost = false
        var modalDialogInAeroHost = false
        var dropdownMenuInAeroHost = false
        var exposedDropdownInAeroHost = false

        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aero"),
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = highContrast,
            ) {
                rootInAeroHost = LocalAeroGlossHost.current
                Column {
                    ThemedSurface {
                        surfaceInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedSurface(applySurfaceTreatment = false) {
                        untreatedSurfaceInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedCard {
                        cardInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedClickableSurface(onClick = {}) {
                        clickableSurfaceInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedViewportOverlay {
                        viewportOverlayInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedDockedSheetSurface {
                        dockedSheetInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedToolPanel(title = "Panel") {
                        toolPanelInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedHudSurface {
                        hudSurfaceInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedTabRow(selectedTabIndex = 0) {
                        tabRowInAeroHost = LocalAeroGlossHost.current
                        ThemedTab(selected = true, onClick = {}, text = { Text("Tab") })
                    }
                    Box {
                        ThemedDropdownMenu(expanded = true, onDismissRequest = {}) {
                            dropdownMenuInAeroHost = LocalAeroGlossHost.current
                        }
                    }
                    ExposedDropdownMenuBox(expanded = true, onExpandedChange = {}) {
                        Box(Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
                        ThemedExposedDropdownMenu(expanded = true, onDismissRequest = {}) {
                            exposedDropdownInAeroHost = LocalAeroGlossHost.current
                        }
                    }
                    ThemedDialog(
                        title = "Dialog",
                        onDismissRequest = {},
                    ) {
                        modalDialogInAeroHost = LocalAeroGlossHost.current
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Root outside any glossed container must not be an Aero gloss host", rootInAeroHost)
        assertTrue("ThemedSurface must provide LocalAeroGlossHost = true", surfaceInAeroHost)
        assertFalse("ThemedSurface(applySurfaceTreatment = false) must not provide LocalAeroGlossHost = true", untreatedSurfaceInAeroHost)
        assertTrue("ThemedCard must provide LocalAeroGlossHost = true", cardInAeroHost)
        assertTrue("ThemedClickableSurface must provide LocalAeroGlossHost = true", clickableSurfaceInAeroHost)
        assertTrue("ThemedViewportOverlay must provide LocalAeroGlossHost = true", viewportOverlayInAeroHost)
        assertTrue("ThemedDockedSheetSurface must provide LocalAeroGlossHost = true", dockedSheetInAeroHost)
        assertTrue("ThemedToolPanel must provide LocalAeroGlossHost = true", toolPanelInAeroHost)
        assertTrue("ThemedHudSurface must provide LocalAeroGlossHost = true", hudSurfaceInAeroHost)
        assertTrue("ThemedTabRow must provide LocalAeroGlossHost = true", tabRowInAeroHost)
        assertTrue("ThemedModalDialog must provide LocalAeroGlossHost = true", modalDialogInAeroHost)
        assertTrue("ThemedDropdownMenu must provide LocalAeroGlossHost = true", dropdownMenuInAeroHost)
        assertTrue("ThemedExposedDropdownMenu must provide LocalAeroGlossHost = true", exposedDropdownInAeroHost)

        // Switching to high-contrast disables SurfaceTreatment.GLOSS across all container hosts
        highContrast = true
        composeRule.waitForIdle()
        assertFalse("ThemedSurface must clear LocalAeroGlossHost in high-contrast", surfaceInAeroHost)
        assertFalse("ThemedCard must clear LocalAeroGlossHost in high-contrast", cardInAeroHost)
        assertFalse("ThemedClickableSurface must clear LocalAeroGlossHost in high-contrast", clickableSurfaceInAeroHost)
        assertFalse("ThemedDockedSheetSurface must clear LocalAeroGlossHost in high-contrast", dockedSheetInAeroHost)
        assertFalse("ThemedToolPanel must clear LocalAeroGlossHost in high-contrast", toolPanelInAeroHost)
        assertFalse("ThemedHudSurface must clear LocalAeroGlossHost in high-contrast", hudSurfaceInAeroHost)
        assertFalse("ThemedTabRow must clear LocalAeroGlossHost in high-contrast", tabRowInAeroHost)
        assertFalse("ThemedModalDialog must clear LocalAeroGlossHost in high-contrast", modalDialogInAeroHost)
        assertFalse("ThemedDropdownMenu must clear LocalAeroGlossHost in high-contrast", dropdownMenuInAeroHost)
        assertFalse("ThemedExposedDropdownMenu must clear LocalAeroGlossHost in high-contrast", exposedDropdownInAeroHost)
    }
}

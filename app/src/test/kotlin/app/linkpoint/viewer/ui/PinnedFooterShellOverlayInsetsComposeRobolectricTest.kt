package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PinnedFooterShellOverlayInsetsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedToolPanelFooterAppliesOverlayInsetWhenStandaloneAndOmitsWhenEmbeddedInSheet() {
        val overlayBottom = 80.dp
        var standaloneInnerInset: Dp? = null
        var embeddedInnerInset: Dp? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(bottom = overlayBottom)) {
                    Box(modifier = Modifier.size(400.dp, 600.dp)) {
                        ThemedToolPanel(
                            title = "Standalone Panel",
                            embeddedInSheet = false,
                            fillHeight = true,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("standalone_panel"),
                            footer = {
                                standaloneInnerInset = LocalShellOverlayInsets.current.calculateBottomPadding()
                                ThemedButton(
                                    onClick = {},
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("standalone_footer_btn"),
                                ) {
                                    Text("Standalone Footer")
                                }
                            },
                        ) {
                            Text("Body")
                        }
                        ThemedToolPanel(
                            title = "Sheet Panel",
                            embeddedInSheet = true,
                            fillHeight = true,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("sheet_panel"),
                            footer = {
                                embeddedInnerInset = LocalShellOverlayInsets.current.calculateBottomPadding()
                                ThemedButton(
                                    onClick = {},
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sheet_footer_btn"),
                                ) {
                                    Text("Sheet Footer")
                                }
                            },
                        ) {
                            Text("Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val standalonePanelBounds = composeRule.onNodeWithTag("standalone_panel").getUnclippedBoundsInRoot()
        val standaloneFooterBounds = composeRule.onNodeWithTag("standalone_footer_btn").getUnclippedBoundsInRoot()
        val sheetFooterBounds = composeRule.onNodeWithTag("sheet_footer_btn").getUnclippedBoundsInRoot()

        assertEquals(0.dp, standaloneInnerInset)
        assertEquals(overlayBottom, embeddedInnerInset)
        val standaloneClearance = standalonePanelBounds.bottom - standaloneFooterBounds.bottom
        assertTrue(
            "Standalone ThemedToolPanel footer must clear 80dp shell overlay inset, got $standaloneClearance",
            standaloneClearance >= overlayBottom,
        )
        val delta = sheetFooterBounds.bottom - standaloneFooterBounds.bottom
        assertTrue(
            "Embedded-in-sheet ThemedToolPanel footer must not add overlay inset (expected ~80dp lower than standalone, got $delta)",
            delta >= 72.dp,
        )
    }

    @Test
    fun destinationsGuidePaneFooterAppliesOverlayInsetAndZeroesInnerScope() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val overlayBottom = 80.dp
        var innerFooterInset: Dp? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(bottom = overlayBottom)) {
                    Column(
                        modifier = Modifier
                            .size(400.dp, 600.dp)
                            .testTag("destinations_host"),
                    ) {
                        DestinationsGuidePane(
                            host = host,
                            activeGrid = Grid.AGNI,
                            destinationsUrl = PlacesUiLogic.destinationsUrlForGrid(Grid.AGNI),
                            reloadKey = "test-footer-insets",
                            onSlurlSelected = {},
                            footerContent = {
                                innerFooterInset = LocalShellOverlayInsets.current.calculateBottomPadding()
                                ThemedButton(
                                    onClick = {},
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("destinations_footer_btn"),
                                ) {
                                    Text("Expand")
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hostBounds = composeRule.onNodeWithTag("destinations_host").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("destinations_footer_btn").getUnclippedBoundsInRoot()

        assertEquals(0.dp, innerFooterInset)
        val clearance = hostBounds.bottom - footerBounds.bottom
        assertTrue(
            "DestinationsGuidePane footer must clear 80dp shell overlay inset, got $clearance",
            clearance >= overlayBottom - 1.dp,
        )
    }
}

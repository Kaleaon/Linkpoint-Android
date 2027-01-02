package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalFrostedCompositeEnvelope
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StandaloneModalSurfaceScopeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val sentinelEnvelope = listOf(Color(0xFF123456), Color(0xFF654321))

    private data class ObservedBackdropLocals(
        val inFrostedHost: Boolean,
        val inAeroGlossHost: Boolean,
        val compositeEnvelope: List<Color>,
    )

    @Composable
    private fun FrostedAndGlossedAncestor(
        layout: LayoutPack,
        glassEnabled: Boolean,
        content: @Composable () -> Unit,
    ) {
        LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
            CompositionLocalProvider(
                LocalGlassEffectsEnabled provides glassEnabled,
                LocalFrostedBackdropHost provides true,
                LocalAeroGlossHost provides true,
                LocalFrostedCompositeEnvelope provides sentinelEnvelope,
            ) {
                content()
            }
        }
    }

    @Test
    fun provideStandaloneModalSurfaceScopeResetsOnlyBackdropLocals() {
        var observedGlassEnabled: Boolean? = null
        var observedLayout: LayoutPack? = null
        var outerLookHash: Int? = null
        var innerLookHash: Int? = null
        var observedBackdrop: ObservedBackdropLocals? = null

        composeRule.setContent {
            FrostedAndGlossedAncestor(
                layout = LayoutPacks.LIQUID_GLASS,
                glassEnabled = true,
            ) {
                outerLookHash = System.identityHashCode(LocalLinkpointLook.current)
                ProvideStandaloneModalSurfaceScope {
                    observedGlassEnabled = LocalGlassEffectsEnabled.current
                    observedLayout = LocalLinkpointLayout.current
                    innerLookHash = System.identityHashCode(LocalLinkpointLook.current)
                    observedBackdrop = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    Text("Scope Probe", modifier = Modifier.testTag("scope_probe"))
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("scope_probe").assertIsDisplayed()
        assertEquals(
            ObservedBackdropLocals(
                inFrostedHost = false,
                inAeroGlossHost = false,
                compositeEnvelope = emptyList(),
            ),
            observedBackdrop,
        )
        assertEquals(true, observedGlassEnabled)
        assertSame(LayoutPacks.LIQUID_GLASS, observedLayout)
        assertEquals(outerLookHash, innerLookHash)
    }

    @Test
    fun themedModalDialogClearsInheritedBackdropAndActivatesInnerFrostedGlass() {
        var directLocals: ObservedBackdropLocals? = null
        var innerFrostedLocals: ObservedBackdropLocals? = null

        composeRule.setContent {
            FrostedAndGlossedAncestor(
                layout = LayoutPacks.LIQUID_GLASS,
                glassEnabled = true,
            ) {
                ThemedModalDialog(
                    onDismissRequest = {},
                    paneTitle = "Frosted Modal Dialog",
                ) { _ ->
                    directLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    ThemedFrostedGlassHost(
                        active = true,
                        modifier = Modifier
                            .size(160.dp)
                            .testTag("modal_dialog_inner_frosted"),
                    ) {
                        innerFrostedLocals = ObservedBackdropLocals(
                            inFrostedHost = LocalFrostedBackdropHost.current,
                            inAeroGlossHost = LocalAeroGlossHost.current,
                            compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                        )
                        Text("Inside Modal Dialog")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("modal_dialog_inner_frosted").assertIsDisplayed()
        assertEquals(
            ObservedBackdropLocals(
                inFrostedHost = false,
                inAeroGlossHost = false,
                compositeEnvelope = emptyList(),
            ),
            directLocals,
        )
        val activated = requireNotNull(innerFrostedLocals)
        assertTrue("Expected inner ThemedFrostedGlassHost to activate Liquid Glass", activated.inFrostedHost)
        assertFalse("Expected LocalAeroGlossHost to remain false", activated.inAeroGlossHost)
        assertTrue("Expected fresh calibrated composite envelope", activated.compositeEnvelope.isNotEmpty())
        assertNotEquals(sentinelEnvelope, activated.compositeEnvelope)
    }

    @Test
    fun accessibleModalOverlayHostClearsInheritedBackdropAndActivatesInnerFrostedGlass() {
        var directLocals: ObservedBackdropLocals? = null
        var innerFrostedLocals: ObservedBackdropLocals? = null

        composeRule.setContent {
            FrostedAndGlossedAncestor(
                layout = LayoutPacks.LIQUID_GLASS,
                glassEnabled = true,
            ) {
                AccessibleModalOverlayHost(
                    paneTitle = "Frosted Overlay Host",
                    onDismiss = {},
                ) { _, _ ->
                    directLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    ThemedFrostedGlassHost(
                        active = true,
                        modifier = Modifier
                            .size(160.dp)
                            .testTag("overlay_host_inner_frosted"),
                    ) {
                        innerFrostedLocals = ObservedBackdropLocals(
                            inFrostedHost = LocalFrostedBackdropHost.current,
                            inAeroGlossHost = LocalAeroGlossHost.current,
                            compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                        )
                        Text("Inside Overlay Host")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("overlay_host_inner_frosted").assertIsDisplayed()
        assertEquals(
            ObservedBackdropLocals(
                inFrostedHost = false,
                inAeroGlossHost = false,
                compositeEnvelope = emptyList(),
            ),
            directLocals,
        )
        val activated = requireNotNull(innerFrostedLocals)
        assertTrue("Expected inner ThemedFrostedGlassHost to activate Liquid Glass", activated.inFrostedHost)
        assertFalse("Expected LocalAeroGlossHost to remain false", activated.inAeroGlossHost)
        assertTrue("Expected fresh calibrated composite envelope", activated.compositeEnvelope.isNotEmpty())
        assertNotEquals(sentinelEnvelope, activated.compositeEnvelope)
    }

    @Test
    fun themedPopupClearsInheritedBackdropAndActivatesInnerFrostedGlass() {
        var directLocals: ObservedBackdropLocals? = null
        var innerFrostedLocals: ObservedBackdropLocals? = null

        composeRule.setContent {
            FrostedAndGlossedAncestor(
                layout = LayoutPacks.LIQUID_GLASS,
                glassEnabled = true,
            ) {
                ThemedPopup(onDismissRequest = {}) {
                    directLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    ThemedFrostedGlassHost(
                        active = true,
                        modifier = Modifier
                            .size(120.dp)
                            .testTag("popup_inner_frosted"),
                    ) {
                        innerFrostedLocals = ObservedBackdropLocals(
                            inFrostedHost = LocalFrostedBackdropHost.current,
                            inAeroGlossHost = LocalAeroGlossHost.current,
                            compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                        )
                        Text("Inside Popup")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("popup_inner_frosted").assertIsDisplayed()
        assertEquals(
            ObservedBackdropLocals(
                inFrostedHost = false,
                inAeroGlossHost = false,
                compositeEnvelope = emptyList(),
            ),
            directLocals,
        )
        val activated = requireNotNull(innerFrostedLocals)
        assertTrue("Expected inner ThemedFrostedGlassHost to activate Liquid Glass", activated.inFrostedHost)
        assertFalse("Expected LocalAeroGlossHost to remain false", activated.inAeroGlossHost)
        assertTrue("Expected fresh calibrated composite envelope", activated.compositeEnvelope.isNotEmpty())
        assertNotEquals(sentinelEnvelope, activated.compositeEnvelope)
    }

    @Test
    fun themedDialogAndBottomSheetClearInheritedEnvelopeAndGlossInFrostedLayout() {
        var dialogLocals: ObservedBackdropLocals? = null
        var sheetLocals: ObservedBackdropLocals? = null

        composeRule.setContent {
            FrostedAndGlossedAncestor(
                layout = LayoutPacks.LIQUID_GLASS,
                glassEnabled = true,
            ) {
                ThemedDialog(
                    title = "Frosted Dialog",
                    onDismissRequest = {},
                ) {
                    dialogLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    Text("Dialog Body", modifier = Modifier.testTag("frosted_dialog_body"))
                }
                ThemedBottomSheet(
                    title = "Frosted Sheet",
                    onDismissRequest = {},
                ) {
                    sheetLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    Text("Sheet Body", modifier = Modifier.testTag("frosted_sheet_body"))
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("frosted_dialog_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("frosted_sheet_body").assertIsDisplayed()

        val observedDialog = requireNotNull(dialogLocals)
        assertFalse("ThemedDialog must clear LocalAeroGlossHost", observedDialog.inAeroGlossHost)
        assertNotEquals(
            "ThemedDialog must not inherit ancestor LocalFrostedCompositeEnvelope",
            sentinelEnvelope,
            observedDialog.compositeEnvelope,
        )

        val observedSheet = requireNotNull(sheetLocals)
        assertFalse("ThemedBottomSheet must clear LocalAeroGlossHost", observedSheet.inAeroGlossHost)
        assertNotEquals(
            "ThemedBottomSheet must not inherit ancestor LocalFrostedCompositeEnvelope",
            sentinelEnvelope,
            observedSheet.compositeEnvelope,
        )
    }

    @Test
    fun allFiveWindowPrimitivesKeepBackdropLocalsClearedWhenGlassDisabled() {
        assertAllFiveWindowPrimitivesCleared(
            layout = LayoutPacks.LIQUID_GLASS,
            glassEnabled = false,
        )
    }

    @Test
    fun allFiveWindowPrimitivesKeepBackdropLocalsClearedInNonFrostedPack() {
        assertAllFiveWindowPrimitivesCleared(
            layout = LayoutPacks.DEFAULT,
            glassEnabled = true,
        )
    }

    private fun assertAllFiveWindowPrimitivesCleared(
        layout: LayoutPack,
        glassEnabled: Boolean,
    ) {
        var modalDialogLocals: ObservedBackdropLocals? = null
        var overlayHostLocals: ObservedBackdropLocals? = null
        var themedDialogLocals: ObservedBackdropLocals? = null
        var bottomSheetLocals: ObservedBackdropLocals? = null
        var popupLocals: ObservedBackdropLocals? = null

        composeRule.setContent {
            FrostedAndGlossedAncestor(
                layout = layout,
                glassEnabled = glassEnabled,
            ) {
                ThemedModalDialog(
                    onDismissRequest = {},
                    paneTitle = "Modal Dialog",
                ) { _ ->
                    modalDialogLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    Box(Modifier.size(16.dp).testTag("cleared_modal_dialog"))
                }
                AccessibleModalOverlayHost(
                    paneTitle = "Overlay Host",
                    onDismiss = {},
                ) { _, _ ->
                    overlayHostLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    Box(Modifier.size(16.dp).testTag("cleared_overlay_host"))
                }
                ThemedDialog(
                    title = "Dialog",
                    onDismissRequest = {},
                ) {
                    themedDialogLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    Box(Modifier.size(16.dp).testTag("cleared_themed_dialog"))
                }
                ThemedBottomSheet(
                    title = "Sheet",
                    onDismissRequest = {},
                ) {
                    bottomSheetLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    Box(Modifier.size(16.dp).testTag("cleared_bottom_sheet"))
                }
                ThemedPopup(onDismissRequest = {}) {
                    popupLocals = ObservedBackdropLocals(
                        inFrostedHost = LocalFrostedBackdropHost.current,
                        inAeroGlossHost = LocalAeroGlossHost.current,
                        compositeEnvelope = LocalFrostedCompositeEnvelope.current,
                    )
                    Box(Modifier.size(16.dp).testTag("cleared_popup"))
                }
            }
        }

        composeRule.waitForIdle()
        val expectedCleared = ObservedBackdropLocals(
            inFrostedHost = false,
            inAeroGlossHost = false,
            compositeEnvelope = emptyList(),
        )
        assertEquals("ThemedModalDialog", expectedCleared, modalDialogLocals)
        assertEquals("AccessibleModalOverlayHost", expectedCleared, overlayHostLocals)
        assertEquals("ThemedDialog", expectedCleared, themedDialogLocals)
        assertEquals("ThemedBottomSheet", expectedCleared, bottomSheetLocals)
        assertEquals("ThemedPopup", expectedCleared, popupLocals)
    }
}

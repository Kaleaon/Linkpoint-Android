package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldToolsModalArchetypeAndLayoutRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else android.R.string.ok
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun modalSheetArchetypeRoutesDenseInspectorsToContentReaderAndLightweightToolsToWorldHudDrawer() {
        val contentReaderTools = setOf(
            ActiveWorldTool.PARCEL_BUDGET,
            ActiveWorldTool.RLVA_AUDIT,
            ActiveWorldTool.GRIEF_GUARD_TRAY,
            ActiveWorldTool.COMBAT_STATUS,
            ActiveWorldTool.VENUE_PROFILE,
        )
        for (tool in contentReaderTools) {
            assertEquals(
                "$tool must resolve to CONTENT_READER",
                AdaptiveSheetArchetype.CONTENT_READER,
                tool.modalSheetArchetype(),
            )
        }

        val lightweightModalTools = listOf(
            ActiveWorldTool.TOOLS_MENU,
            ActiveWorldTool.VOICE_MIXER,
            ActiveWorldTool.LOVENSE_CONTROL,
            ActiveWorldTool.LSL_BRIDGE,
            ActiveWorldTool.AVATAR_HEALTH,
            ActiveWorldTool.VISUAL_COMFORT,
            ActiveWorldTool.GESTURES,
            ActiveWorldTool.TARGET_PICKER,
        )
        for (tool in lightweightModalTools) {
            assertEquals(
                "$tool must remain on WORLD_HUD_DRAWER",
                AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                tool.modalSheetArchetype(),
            )
        }
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun worldModalToolSheetRenders480DpTrailingSheetForContentReaderAt768Dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldModalToolSheet(
                    onDismissRequest = {},
                    isToolsMenu = false,
                    paneTitleText = "Parcel Budget",
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    accentColor = Color.Cyan,
                    closeTestTag = "world_tools_close_button",
                    playTransitionSound = false,
                    headerFocusRequester = remember { FocusRequester() },
                    archetype = ActiveWorldTool.PARCEL_BUDGET.modalSheetArchetype(),
                ) {
                    Text("Inspector Body")
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "CONTENT_READER trailing sheet width (${sheetBounds.width}) should be ~480.dp at 768dp",
            sheetBounds.width in 476.dp..484.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun worldModalToolSheetRenders560DpCenteredModalForContentReaderAt1280Dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldModalToolSheet(
                    onDismissRequest = {},
                    isToolsMenu = false,
                    paneTitleText = "Parcel Budget",
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    accentColor = Color.Cyan,
                    closeTestTag = "world_tools_close_button",
                    playTransitionSound = false,
                    headerFocusRequester = remember { FocusRequester() },
                    archetype = ActiveWorldTool.PARCEL_BUDGET.modalSheetArchetype(),
                ) {
                    Text("Inspector Body")
                }
            }
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
        assertTrue(
            "CONTENT_READER centered modal width (${modalBounds.width}) should be ~560.dp at 1280dp",
            modalBounds.width in 556.dp..564.dp,
        )
        assertTrue(
            "CONTENT_READER at 1280dp should not render as adaptive_trailing_side_sheet",
            composeRule.onAllNodesWithTag("adaptive_trailing_side_sheet", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun worldModalToolSheetRenders520DpCenteredModalUnderPressAt1280Dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                WorldModalToolSheet(
                    onDismissRequest = {},
                    isToolsMenu = false,
                    paneTitleText = "Parcel Budget",
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    accentColor = Color.Cyan,
                    closeTestTag = "world_tools_close_button",
                    playTransitionSound = false,
                    headerFocusRequester = remember { FocusRequester() },
                    archetype = ActiveWorldTool.PARCEL_BUDGET.modalSheetArchetype(),
                ) {
                    Text("Inspector Body")
                }
            }
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
        assertTrue(
            "CONTENT_READER centered modal width under Press (${modalBounds.width}) should be ~520.dp at 1280dp",
            modalBounds.width in 516.dp..524.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun scriptDebugCommandBarRendersSingleRowAt480DpDockedWidth() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.width(HUD_DOCKED_CONTENT_READER_DRAWER_WIDTH)) {
                    ScriptDebugConsoleSheet(
                        state = ScriptDebugState(),
                        selectedObjectId = null,
                        onSelectObjectTab = {},
                        canInspectObject = { false },
                        onInspectObject = {},
                        onMuteObject = { _, _ -> },
                        onClearObject = {},
                        onClearAll = {},
                        mirrorToLocalChat = false,
                        onToggleMirrorToLocalChat = {},
                        clearOnClose = false,
                        onToggleClearOnClose = {},
                        onCopyText = {},
                        onSendCommand = { _, _, _ -> true },
                        canSendCommands = true,
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val channelBounds = composeRule.onNodeWithTag("script_debug_channel_pill").getUnclippedBoundsInRoot()
        val sendBounds = composeRule.onNodeWithTag("script_debug_send_button").getUnclippedBoundsInRoot()
        val topDeltaDp = abs((channelBounds.top - sendBounds.top).value)
        assertTrue(
            "Expected single-row command bar at 480dp (channel top=${channelBounds.top}, send top=${sendBounds.top})",
            topDeltaDp <= 12f,
        )
        assertTrue(
            "Expected send button (${sendBounds.left}) to sit to the right of channel pill (${channelBounds.right})",
            sendBounds.left > channelBounds.right,
        )
    }
}

package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class WorldMinimapClearMarksUndoComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                when (name) {
                    "shell_undo_action" -> UiComponentsR.string.alpha_body_map_undo_cd

                    else -> {
                        val id = app.resources.getIdentifier(name, "string", app.packageName)
                        if (id != 0) id else UiComponentsR.string.account_scope_reset_action
                    }
                }
            },
            pluralProvider = { name ->
                val id = app.resources.getIdentifier(name, "plurals", app.packageName)
                if (id != 0) id else UiComponentsR.plurals.chat_jump_to_bottom_new_messages
            },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun clearAllMarksShowsUndoSnackbarAndRestoresPreviousColorsWithoutClobberingConcurrentMarks() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("minimap_clear_marks_undo_prefs", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        try {
            val alice = UUID.fromString("11111111-1111-4111-8111-111111111111")
            val bob = UUID.fromString("22222222-2222-4222-8222-222222222222")
            val carol = UUID.fromString("33333333-3333-4333-8333-333333333333")
            host.setAvatarMarkColor(alice, MiniMapMarkColor.RED)
            host.setAvatarMarkColor(bob, MiniMapMarkColor.YELLOW)

            val yawFlow = MutableStateFlow(0f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val snackbarHostState = remember { SnackbarHostState() }
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            WorldMinimapHud(
                                host = host,
                                miniMapState = MiniMapState(visible = true, rotateWithCamera = false),
                                cameraYawFlow = yawFlow,
                                rlvaEnabled = false,
                                showMinimap = true,
                                topClearance = 0.dp,
                            )
                            LinkpointSnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("minimap_menu_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("minimap_menu_clear_all_marks")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            assertTrue(host.avatarMarkColors.value.isEmpty())

            // Simulate a concurrent mark added before Undo is pressed
            host.setAvatarMarkColor(carol, MiniMapMarkColor.GREEN)
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            assertEquals(MiniMapMarkColor.RED, host.avatarMarkColors.value[alice])
            assertEquals(MiniMapMarkColor.YELLOW, host.avatarMarkColors.value[bob])
            assertEquals(MiniMapMarkColor.GREEN, host.avatarMarkColors.value[carol])
        } finally {
            host.close()
        }
    }
}

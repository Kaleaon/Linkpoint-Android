package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w600dp-h800dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InviteGroupMemberDialogFocusRetentionComposeRobolectricTest {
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
                if (id != 0) id else FeatureSocialR.string.group_invite_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun inviteSearchInputRetainsFocusAndTextAcrossFontScaleStackingTransitions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        val fontScale = mutableFloatStateOf(1f)
        val searchActionLabel = app.getString(FeatureSocialR.string.group_invite_search_action)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    var query by remember { mutableStateOf("") }
                    var selectedInvitee by remember { mutableStateOf<Pair<UUID, String>?>(null) }
                    var selectedRoleId by remember { mutableStateOf(Messages.NULL_UUID) }
                    var roleMenuExpanded by remember { mutableStateOf(false) }
                    var submitError by remember { mutableStateOf<String?>(null) }
                    InviteGroupMemberDialogBody(
                        host = host,
                        isConnected = true,
                        roles = emptyList(),
                        candidates = emptyList(),
                        searchQuery = query,
                        onSearchQueryChange = { query = it },
                        selectedInvitee = selectedInvitee,
                        onSelectInvitee = { selectedInvitee = it },
                        selectedRoleId = selectedRoleId,
                        onSelectRoleId = { selectedRoleId = it },
                        selectedRoleLabel = "Everyone",
                        roleMenuExpanded = roleMenuExpanded,
                        onRoleMenuExpandedChange = { roleMenuExpanded = it },
                        disconnectedMsg = "Disconnected",
                        submitError = submitError,
                        onSubmitErrorChange = { submitError = it },
                    )
                }
            }
        }

        val input = composeRule.onNodeWithTag("group_invite_search_input")
        val searchButton = composeRule.onNodeWithText(searchActionLabel)
        composeRule.waitForIdle()

        val _ = input.requestFocus().assertIsFocused()
        input.performTextInput("Elena")
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // Cross the 1.5f stacking threshold -> Column layout while preserving focus and text.
        composeRule.runOnIdle { fontScale.floatValue = 1.6f }
        composeRule.waitForIdle()
        assertTrue(searchButton.getUnclippedBoundsInRoot().top > input.getUnclippedBoundsInRoot().top)
        val _ = input.assertIsFocused()
        input.performTextInput(" V")
        val _ = input.assertTextContains("Elena V")

        // Return below 1.5f -> Row layout while preserving focus and text.
        composeRule.runOnIdle { fontScale.floatValue = 1f }
        composeRule.waitForIdle()
        assertTrue(searchButton.getUnclippedBoundsInRoot().left >= input.getUnclippedBoundsInRoot().right)
        val _ = input.assertIsFocused()
        input.performTextInput("ance")
        val _ = input.assertTextContains("Elena Vance")
    }

    @Test
    fun inviteGroupMemberDialogRendersSearchInputAndSendAction() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InviteGroupMemberDialog(
                    host = host,
                    group = GroupInfo(
                        id = UUID.fromString("11111111-2222-3333-4444-555555555555"),
                        name = "Builders",
                        acceptNotices = true,
                    ),
                    roles = emptyList(),
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_invite_search_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_invite_send_button").assertIsDisplayed()
    }
}

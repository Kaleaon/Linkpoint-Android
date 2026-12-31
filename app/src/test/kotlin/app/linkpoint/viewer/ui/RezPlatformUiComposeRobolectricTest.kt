package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RezPlatformUiComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.session.rlva.clearAll()
        app.host.setRlvaEnabled(false)
        app.host.setRezPlatformSizeMeters(5f)
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(session: ViewerSession) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, UUID.randomUUID())

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
    }

    @Test
    fun createTabShowsRezPlatformChipWithMinimumTouchTargetAndReportsStatusOnTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)
        var lastStatus: Pair<String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        rezPlatformSizeMeters = 20f,
                        onStatus = { msg, isError -> lastStatus = msg to isError },
                    )
                }
            }
        }

        val chip = composeRule.onNodeWithTag("build_rez_platform")
        val _ = chip.performScrollTo().assertIsDisplayed()
        val _ = chip.assertIsEnabled()
        val _ = chip.assertHeightIsAtLeast(48.dp)
        val _ = chip.assertTextContains("Rez Platform (20m)", substring = true)

        val _ = chip.performClick()
        composeRule.waitForIdle()
        assertEquals("Rezzed 20m platform beneath avatar", lastStatus?.first)
        assertFalse(lastStatus?.second ?: true)
    }

    @Test
    fun createTabDisablesRezPlatformChipWhenRlvaBlocksRez() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = false,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        rezPlatformSizeMeters = 5f,
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule
            .onNodeWithTag("build_rez_platform")
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun createTabHidesRezPlatformChipInOfflineMode() {
        val offlineState = OfflineBuildStudioState(scene = SceneStore())
        val offlineBackend = OfflineSceneBuildBackend(state = offlineState)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = offlineBackend,
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("build_rez_platform").assertDoesNotExist()
    }

    @Test
    fun chatSettingsSectionListsRezplatAndExposesDefaultPlatformSizeSlider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setChatBarCommandLineEnabled(true)
        app.host.setRezPlatformSizeMeters(16f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SettingsChatCommandAndAutoReplaceSection(
                        host = app.host,
                        buttonShape = RoundedCornerShape(12.dp),
                    )
                }
            }
        }

        val _ = composeRule
            .onNodeWithTag("settings_chat_bar_command_line_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("rezplat", substring = true)

        val _ = composeRule
            .onNodeWithTag("settings_chat_rez_platform_size_slider")
            .performScrollTo()
            .assertIsDisplayed()
    }
}

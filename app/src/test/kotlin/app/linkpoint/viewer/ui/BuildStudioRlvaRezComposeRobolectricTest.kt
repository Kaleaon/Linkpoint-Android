package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that Build Studio Create tab disables prim
 * creation and duplication controls reactively under RLVa `@rez=n`, shows the localized RLVa
 * banner, keeps non-rez controls enabled, and suppresses success status on session race blocks.
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioRlvaRezComposeRobolectricTest {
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
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(session: ViewerSession) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED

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
    fun createTabDisablesRezAndDuplicateChipsAndShowsBannerWhenRlvaBlocksRez() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(localId = 101L, fullId = UUID.randomUUID())
        val expectedBannerText = app.getString(R.string.core_notice_rlva_rez_restricted)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        isConnected = true,
                        rlvaAllowsRez = false,
                        multiSelectEnabled = false,
                        canLink = true,
                        effectiveSelectedIds = listOf(101L, 102L),
                        rootLocalId = 101L,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val banner = composeRule.onNodeWithTag("build_rlva_rez_restricted_banner")
        val _ = banner.assertIsDisplayed()
        val _ = banner.assertTextContains(expectedBannerText, substring = true)

        for (preset in PrimPreset.entries) {
            val _ = composeRule
                .onNodeWithTag("build_rez_${preset.name.lowercase()}")
                .performScrollTo()
                .assertIsNotEnabled()
        }
        val _ = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.CREATE_SELECTED_ACTIONS))
            .performScrollTo()
            .performClick()
        val _ = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.CREATE_SELECTION_LINKING))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_duplicate").performScrollTo().assertIsNotEnabled()

        // Non-rez controls remain enabled when connected
        val _ = composeRule.onNodeWithTag("build_multi_select_toggle").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("build_link").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("build_delink").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("build_delete").performScrollTo().assertIsEnabled()
    }

    @Test
    fun buildStudioSheetReactivelyDisablesAndReenablesRezControlsOnRlvaChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)
        app.host.setRlvaEnabled(true)
        val selected = SimObject(localId = 202L, fullId = UUID.randomUUID())
        val controllerId = UUID.randomUUID()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = selected,
                    initialTab = BuildStudioTab.CREATE,
                    onClose = {},
                )
            }
        }

        // Initially unrestricted: rez and duplicate chips enabled, no RLVa banner
        composeRule.onNodeWithTag("build_rlva_rez_restricted_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("build_rez_box").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.CREATE_SELECTED_ACTIONS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_duplicate").performScrollTo().assertIsEnabled()

        // Apply @rez=n while Build Studio is already open
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@rez=n")
            app.host.session.setRlvaEnabled(true)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_rlva_rez_restricted_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_rez_box").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_duplicate").performScrollTo().assertIsNotEnabled()

        // Lift @rez=y: controls re-enable and banner disappears
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@rez=y")
            app.host.session.setRlvaEnabled(true)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("build_rlva_rez_restricted_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("build_rez_box").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("build_duplicate").performScrollTo().assertIsEnabled()
    }

    @Test
    fun createTabDoesNotEmitSuccessStatusWhenSessionBlocksRezRace() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@rez=n")

        val selected = SimObject(localId = 303L, fullId = UUID.randomUUID())
        val statusEvents = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        isConnected = true,
                        // Simulate a click racing a stale UI state before rlvaAllowsRez flips false
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = listOf(303L),
                        rootLocalId = 303L,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        onStatus = { message, isError -> statusEvents += message to isError },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_rez_box").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.CREATE_SELECTED_ACTIONS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_duplicate").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Build Studio must not report success status when ViewerSession blocks rez/duplicate, got: $statusEvents",
            statusEvents.isEmpty(),
        )
    }
}

package app.linkpoint.viewer.ui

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
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose tests verifying that [BuildStudioSheet] displays the localized
 * RLVa edit-blocked banner and disables mutation actions reactively under `@edit=n` and
 * `@editobj:<uuid>=n`.
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioRlvaEditComposeRobolectricTest {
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
        syncRlvaRestrictions(app.host.session)
        app.host.setRlvaEnabled(false)
        app.host.session.scene.clear()
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictions(session: ViewerSession) {
        val restrictionsField = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions")
        restrictionsField.isAccessible = true
        val restrictionsFlow = restrictionsField.get(session) as MutableStateFlow<List<RlvaRestriction>>
        restrictionsFlow.value = session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(session: ViewerSession, selfId: UUID, objId: UUID): SimObject {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value = mapOf(
            objId to ObjectPropertiesInfo(
                objectId = objId,
                name = "Editable Cube",
                ownerId = selfId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)

        val selected = SimObject(localId = 303L, fullId = objId, ownerId = selfId)
        session.scene.clear()
        session.scene.putForTest(selected)
        return selected
    }

    @Test
    fun buildStudioSheetShowsEditBlockedBannerAndDisablesMutationsUnderEditAndEditObj() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111113")
        val objId = UUID.fromString("22222222-2222-4222-8222-222222222224")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333335")
        val selected = configureConnectedSession(app.host.session, selfId, objId)
        val expectedBanner = app.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted)

        app.host.setRlvaEnabled(true)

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

        // Initially unrestricted: no edit banner, delink is enabled.
        composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.CREATE_SELECTED_ACTIONS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_delink").performScrollTo().assertIsEnabled()

        // Apply global @edit=n -> edit banner appears and delink disables.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit=n")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()

        val banner = composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").performScrollTo()
        val _ = banner.assertIsDisplayed()
        val _ = banner.assertTextContains(expectedBanner, substring = true)
        val _ = composeRule.onNodeWithTag("build_delink").performScrollTo().assertIsNotEnabled()

        // Exempt object via @edit:<uuid>=add -> banner disappears and delink re-enables.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit:$objId=add")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("build_delink").performScrollTo().assertIsEnabled()

        // Apply per-object @editobj:<uuid>=n -> banner reappears and delink disables again.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit=y,editobj:$objId=n")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_delink").performScrollTo().assertIsNotEnabled()
    }
}

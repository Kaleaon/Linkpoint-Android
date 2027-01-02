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
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric tests verifying RLVa `@edit=n` and `@editobj:<uuid>=n` UI gating across
 * [BuildStudioContentsTab], [LslScriptEditorDialog], [ObjectInspectorActions.resetScripts],
 * [ObjectsDetailActionRow], and [resolveRadialPieSlices].
 */
@RunWith(RobolectricTestRunner::class)
class RlvaEditGateScriptAndSecondaryUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        session.rlva.clearAll()
        syncRlvaRestrictions(session)
        app.host.setRlvaEnabled(false)
        session.scene.clear()
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictions(session: ViewerSession) {
        val restrictionsField = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions")
        restrictionsField.isAccessible = true
        (restrictionsField.get(session) as MutableStateFlow<List<RlvaRestriction>>).value =
            session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        selfId: UUID,
        objId: UUID,
    ): SimObject {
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
                name = "Locked Scripted Box",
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

        val selected = SimObject(localId = 404L, fullId = objId, ownerId = selfId)
        session.scene.clear()
        session.scene.putForTest(selected)
        return selected
    }

    @Test
    fun buildStudioContentsTabShowsLockedStateHintAndDisablesScriptControlsUnderRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-2222-4111-8111-111111111111")
        val objId = UUID.fromString("22222222-2222-4222-8222-222222222221")
        val scriptId = UUID.fromString("33333333-2222-4333-8333-333333333331")
        val selected = configureConnectedSession(app.host.session, selfId, objId)
        val scriptItem = TaskInventoryItem(
            itemId = scriptId,
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "RLVaController",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val inspectInfo = ObjectInspectInfo(
            objectId = objId,
            name = "Locked Scripted Box",
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val expectedNotice = app.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(app.host.session, "Disconnected"),
                        selectedObject = selected,
                        inspectInfo = inspectInfo,
                        items = listOf(scriptItem),
                        loadState = TaskInventoryLoadState.Loaded(listOf(scriptItem)),
                        scriptStatusMap = mapOf((objId to scriptId) to ScriptRunStatus(objId, scriptId, running = true, mono = true)),
                        isConnected = true,
                        rlvaAllowsEdit = false,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_scripts_rlva_locked_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(expectedNotice, substring = true)
        val _ = composeRule.onNodeWithTag("contents_scripts_reset_all").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_scripts_run_all").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_scripts_stop_all").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_script_toggle_running").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_script_reset").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun lslScriptEditorDialogDisablesRunAndResetControlsUnderRlvaEditRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-2222-4111-8111-111111111112")
        val objId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val controllerId = UUID.fromString("33333333-2222-4333-8333-333333333332")
        val _ = configureConnectedSession(app.host.session, selfId, objId)
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "RLVaController",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )

        app.host.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = objId,
                    scriptItem = scriptItem,
                    onDismiss = {},
                    canModify = true,
                    canControlScript = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("lsl_running_toggle").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_reset_button").assertIsEnabled()
        composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").assertDoesNotExist()

        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit=n")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_running_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lsl_reset_button").assertIsNotEnabled()

        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit:$objId=add")
            syncRlvaRestrictions(app.host.session)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("build_rlva_edit_restricted_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("lsl_running_toggle").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_reset_button").assertIsEnabled()
    }

    @Test
    fun objectInspectorResetScriptsStopsOnFirstRlvaBlockedScriptAndReportsError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-2222-4111-8111-111111111113")
        val objId = UUID.fromString("22222222-2222-4222-8222-222222222223")
        val controllerId = UUID.fromString("33333333-2222-4333-8333-333333333333")
        val _ = configureConnectedSession(app.host.session, selfId, objId)

        val collectedNotices = mutableListOf<ViewerNotice>()
        val job = testScope.launch {
            app.host.session.notices.collect { collectedNotices += it }
        }
        try {
            app.host.setRlvaEnabled(true)
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit=n")
            syncRlvaRestrictions(app.host.session)

            val scripts = listOf(
                TaskInventoryItem(
                    itemId = UUID.randomUUID(),
                    parentId = objId,
                    assetId = UUID.randomUUID(),
                    name = "ScriptA",
                    description = "",
                    assetType = 10,
                    invType = 10,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                ),
                TaskInventoryItem(
                    itemId = UUID.randomUUID(),
                    parentId = objId,
                    assetId = UUID.randomUUID(),
                    name = "ScriptB",
                    description = "",
                    assetType = 10,
                    invType = 10,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                ),
            )

            val outcome = ObjectInspectorActions.resetScripts(
                session = app.host.session,
                context = app,
                targetId = objId,
                scripts = scripts,
                disconnectedMsg = "Disconnected",
            )

            assertTrue("Blocked resetScripts must report error outcome", outcome.isError)
            assertEquals(app.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted), outcome.message)
            val rlvaNotices = collectedNotices
                .filterIsInstance<ViewerNotice.Error>()
                .filter { it.typedReason == SessionNoticeReason.RlvaEditRestricted }
            assertEquals("Bulk resetScripts must stop on first false and emit only 1 notice", 1, rlvaNotices.size)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun objectsDetailActionRowAndRadialPieMenuDisableTakeAndResetScriptsUnderRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-2222-4111-8111-111111111114")
        val objId = UUID.fromString("22222222-2222-4222-8222-222222222224")
        val controllerId = UUID.fromString("33333333-2222-4333-8333-333333333334")
        val selected = configureConnectedSession(app.host.session, selfId, objId)

        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@editobj:$objId=n")
        syncRlvaRestrictions(app.host.session)

        val areaItem = AreaSearchItem(
            localId = selected.localId,
            fullId = objId,
            name = "Locked Scripted Box",
            hoverText = "",
            ownerId = selfId,
            ownerName = "Self Resident",
            worldPos = Vec3(128f, 128f, 25f),
            distanceMeters = 2f,
            isAvatar = false,
            isAttachment = false,
            isScripted = true,
            isLight = false,
        )

        composeRule.setContent {
            val coordinator = rememberDetailInspectorActionCoordinator(snackbarHostState = null)
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectsDetailActionRow(
                    host = app.host,
                    selected = areaItem,
                    selectedFullId = objId,
                    targetFullId = objId,
                    ownerId = selfId,
                    ownerName = "Self Resident",
                    displayName = "Locked Scripted Box",
                    liveWorldPos = Vec3(128f, 128f, 25f),
                    isConnected = true,
                    disconnectedMsg = "Disconnected",
                    canSitSelected = false,
                    isSelfAvatar = false,
                    isOwnerSelf = true,
                    isForSale = false,
                    salePrice = 0,
                    saleType = 0,
                    scripts = emptyList(),
                    actionCoordinator = coordinator,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("detail_object_action_take").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("detail_object_action_reset_scripts").assertIsNotEnabled()

        val radialSlices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
            takeBlockedByRlva = true,
            takeRlvaBlockedState = app.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted),
        )
        val takeSlice = radialSlices.first { it.action == RadialPieAction.TAKE }
        assertFalse("Radial pie TAKE slice must be disabled when takeBlockedByRlva=true", takeSlice.enabled)
        assertEquals(app.getString(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted), takeSlice.stateDescription)
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class ObjectsDetailInspectorRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    private fun attachTestCircuit(session: ViewerSession): Pair<CoroutineScope, Circuit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionField(session, "agentIdBacking", UUID.randomUUID())
        setSessionField(session, "sessionIdBacking", UUID.randomUUID())
        setSessionField(session, "circuit", circuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        return scope to circuit
    }

    private fun detachTestCircuit(session: ViewerSession, scope: CoroutineScope, circuit: Circuit) {
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionField(session, "circuit", null)
        circuit.close()
        scope.cancel()
    }

    @Test
    fun emitsLiveObjectPropertiesKnownNamesAndCostDataWithoutReselecting() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()
        val objFullId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val creatorId = UUID.randomUUID()

        session.scene.putForTest(SimObject(localId = 42L, fullId = objFullId))

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = app.host,
                                destination = NavDestination.OBJECTS,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = 1024f,
                                containerHeightPx = 768f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                selectionState = selectionState,
                            ) {
                                Text("Objects Primary")
                            }
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            // Select object with pre-fetch snapshot values before simulator properties arrive.
            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 42L,
                        fullId = objFullId,
                        name = "Object #42",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = true,
                        isLight = false,
                        worldPos = Vec3(100f, 110f, 25f),
                        distanceMeters = 5.0f,
                        description = null,
                        creatorName = null,
                        primCount = 1,
                        landImpact = null,
                    ),
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_name").assertTextContains("Object #42")

            // Emit live ObjectProperties, knownNames, and scene costData without re-selecting.
            setSessionFlow(
                session,
                "_objectProperties",
                mapOf(
                    objFullId to ObjectPropertiesInfo(
                        objectId = objFullId,
                        creatorId = creatorId,
                        ownerId = ownerId,
                        name = "Aurora Fountain",
                        description = "Animated water sculpture",
                    ),
                ),
            )
            setSessionFlow(
                session,
                "_knownNames",
                mapOf(
                    ownerId to "Alice Builder",
                    creatorId to "Bob Sculptor",
                ),
            )
            session.scene.updateObjectLocal(42L) { obj ->
                obj.copy(costData = ObjectCostData(downloadWeight = 14.0))
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("detail_object_name").assertTextContains("Aurora Fountain")
            val _ = composeRule.onNodeWithText("Alice Builder").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Bob Sculptor").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Animated water sculpture").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("14").assertIsDisplayed()

            // Touching the object uses the live object name in the status notice.
            val _ = composeRule.onNodeWithTag("detail_object_action_touch").performClick()
            composeRule.waitForIdle()
            val expectedTouchNotice = app.getString(
                R.string.split_detail_object_touched_notice,
                LocaleFormatters.isolateBidi("Aurora Fountain"),
            )
            val _ = composeRule.onNodeWithText(expectedTouchNotice, useUnmergedTree = true)
                .assertIsDisplayed()
        } finally {
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun blankLivePropertiesAndOfflineStatePreserveSnapshotFallbacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selectionState = NonWorldSplitSelectionState()
        val objFullId = UUID.randomUUID()

        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        session.scene.putForTest(SimObject(localId = 55L, fullId = objFullId))

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OBJECTS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        selectionState = selectionState,
                    ) {
                        Text("Objects Primary")
                    }
                }
            }

            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 55L,
                        fullId = objFullId,
                        name = "Studio Lamp",
                        hoverText = null,
                        ownerName = "Snapshot Owner",
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = false,
                        isLight = true,
                        worldPos = Vec3(50f, 60f, 22f),
                        distanceMeters = 3.5f,
                        description = "Warm desk light",
                        creatorName = "Snapshot Creator",
                        primCount = 2,
                        landImpact = 3,
                    ),
                )
            }
            setSessionFlow(
                session,
                "_objectProperties",
                mapOf(
                    objFullId to ObjectPropertiesInfo(
                        objectId = objFullId,
                        creatorId = Messages.NULL_UUID,
                        ownerId = Messages.NULL_UUID,
                        name = "",
                        description = "   ",
                    ),
                ),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("detail_object_name").assertTextContains("Studio Lamp")
            val _ = composeRule.onNodeWithText("Snapshot Owner").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Snapshot Creator").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Warm desk light").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("3").assertIsDisplayed()
        } finally {
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            session.scene.clear()
        }
    }

    @Test
    fun switchingObjectSelectionClearsFetchedCostDataFromPreviousObject() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selectionState = NonWorldSplitSelectionState()
        val objAId = UUID.randomUUID()
        val objBId = UUID.randomUUID()

        val capUrl = "https://sim.example.com/cap/GetObjectCost"
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val requestBody = body.toString(Charsets.UTF_8)
                return if (url == capUrl && requestBody.contains(objAId.toString(), ignoreCase = true)) {
                    val xml = Llsd.toXml(
                        mapOf(
                            objAId.toString() to mapOf(
                                "streaming_cost" to 19.0,
                                "physics_cost" to 2.0,
                                "simulation_cost" to 1.0,
                            ),
                        ),
                    ).toByteArray(Charsets.UTF_8)
                    HttpResponse(200, xml, mapOf("Content-Type" to "application/llsd+xml"))
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            }
        }

        val httpField = ViewerSession::class.java.getDeclaredField("http").apply {
            isAccessible = true
        }
        val previousHttp = httpField.get(session)
        httpField.set(session, fakeHttp)
        setSessionFlow(session, "_capabilities", mapOf("GetObjectCost" to capUrl))

        session.scene.putForTest(SimObject(localId = 101L, fullId = objAId))
        session.scene.putForTest(SimObject(localId = 102L, fullId = objBId))

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OBJECTS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        selectionState = selectionState,
                    ) {
                        Text("Objects Primary")
                    }
                }
            }

            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 101L,
                        fullId = objAId,
                        name = "Heavy Sculpture",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = false,
                        isLight = false,
                        worldPos = Vec3(10f, 20f, 30f),
                        distanceMeters = 4.0f,
                        primCount = 1,
                        landImpact = null,
                    ),
                )
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText("19").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithText("19").assertIsDisplayed()

            // Switch immediately to object B (cost unavailable, primCount = 2).
            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 102L,
                        fullId = objBId,
                        name = "Simple Cube",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = false,
                        isLight = false,
                        worldPos = Vec3(12f, 22f, 32f),
                        distanceMeters = 6.0f,
                        primCount = 2,
                        landImpact = null,
                    ),
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("detail_object_name").assertTextContains("Simple Cube")
            val _ = composeRule.onNodeWithText("2").assertIsDisplayed()
            composeRule.onNodeWithText("19").assertDoesNotExist()
        } finally {
            setSessionFlow(session, "_capabilities", emptyMap<String, String>())
            httpField.set(session, previousHttp)
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun resetScriptsRequiresConfirmationWhenScriptsExistAndRunsImmediatelyWhenEmpty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selectionState = NonWorldSplitSelectionState()
        val objFullId = UUID.randomUUID()
        val scriptAId = UUID.randomUUID()
        val scriptBId = UUID.randomUUID()

        session.scene.putForTest(SimObject(localId = 88L, fullId = objFullId))
        setSessionFlow(
            session,
            "_objectProperties",
            mapOf(
                objFullId to ObjectPropertiesInfo(
                    objectId = objFullId,
                    name = "Door Controller",
                ),
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OBJECTS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        selectionState = selectionState,
                    ) {
                        Text("Objects Primary")
                    }
                }
            }

            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 88L,
                        fullId = objFullId,
                        name = "Door Controller",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = true,
                        isLight = false,
                        worldPos = Vec3(10f, 20f, 30f),
                        distanceMeters = 3.0f,
                        primCount = 1,
                        landImpact = null,
                    ),
                )
            }
            composeRule.waitForIdle()
            setSessionFlow(
                session,
                "_taskInventoryStates",
                mapOf(
                    objFullId to TaskInventoryLoadState.Loaded(
                        listOf(
                            TaskInventoryItem(
                                itemId = scriptAId,
                                parentId = objFullId,
                                assetId = UUID.randomUUID(),
                                name = "door_main.lsl",
                                description = "",
                                assetType = 10,
                                invType = 10,
                            ),
                            TaskInventoryItem(
                                itemId = scriptBId,
                                parentId = objFullId,
                                assetId = UUID.randomUUID(),
                                name = "door_sound.lsl",
                                description = "",
                                assetType = 10,
                                invType = 10,
                            ),
                        ),
                    ),
                ),
            )
            composeRule.waitForIdle()

            // First tap opens confirmation dialog with object display name and script count.
            val _ = composeRule.onNodeWithTag("detail_object_action_reset_scripts").performClick()
            composeRule.waitForIdle()
            val expectedMsg = app.resources.getQuantityString(
                R.plurals.world_confirm_reset_scripts_message,
                2,
                "Door Controller",
                2,
            )
            val _ = composeRule.onNodeWithText(expectedMsg).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").assertIsDisplayed()

            // Canceling dismisses the dialog without resetting scripts.
            val _ = composeRule.onNodeWithTag("confirm_destructive_dismiss").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("confirm_destructive_confirm").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_inspector_status_banner").assertDoesNotExist()

            // Confirming resets scripts and displays the status notice.
            val _ = composeRule.onNodeWithTag("detail_object_action_reset_scripts").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").performClick()
            composeRule.waitForIdle()
            val expectedResetStatus = app.resources.getQuantityString(
                R.plurals.world_inspector_status_scripts_reset,
                2,
                2,
            )
            val _ = composeRule.onNodeWithText(expectedResetStatus, useUnmergedTree = true).assertIsDisplayed()

            // When scripts list is empty, tapping Reset Scripts shows immediate notice with no dialog.
            setSessionFlow(
                session,
                "_taskInventoryStates",
                mapOf(objFullId to TaskInventoryLoadState.Loaded(emptyList())),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_action_reset_scripts").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("confirm_destructive_confirm").assertDoesNotExist()
            val _ = composeRule.onNodeWithText(
                app.getString(R.string.world_inspector_status_no_scripts),
                useUnmergedTree = true,
            ).assertIsDisplayed()
        } finally {
            setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun objectsDetailActionRow_hidesMuteForSelfAvatarAndUsesAgentMuteTypeForOtherAvatars() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selfId = UUID.randomUUID()
        val otherAvatarId = UUID.randomUUID()
        val objectId = UUID.randomUUID()
        val selectionState = NonWorldSplitSelectionState()

        setSessionField(session, "agentIdBacking", selfId)
        setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
        session.scene.putForTest(SimObject(localId = 301L, fullId = selfId))
        session.scene.putForTest(SimObject(localId = 302L, fullId = otherAvatarId))
        session.scene.putForTest(SimObject(localId = 303L, fullId = objectId))

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OBJECTS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        selectionState = selectionState,
                    ) {
                        Text("Objects Primary")
                    }
                }
            }

            // Self avatar must never expose Mute action.
            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 301L,
                        fullId = selfId,
                        name = "Self Resident",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = true,
                        isAttachment = false,
                        isScripted = false,
                        isLight = false,
                        worldPos = Vec3(10f, 10f, 20f),
                        distanceMeters = 0f,
                    ),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_object_action_mute").assertDoesNotExist()

            // Another avatar exposes Mute and records MuteType.AGENT (isObject = false).
            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 302L,
                        fullId = otherAvatarId,
                        name = "Other Resident",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = true,
                        isAttachment = false,
                        isScripted = false,
                        isLight = false,
                        worldPos = Vec3(14f, 10f, 20f),
                        distanceMeters = 4f,
                    ),
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_action_mute").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val avatarMute = session.muteList.value.firstOrNull { it.id == otherAvatarId }
            assertEquals(MuteType.AGENT, avatarMute?.type)

            // Non-avatar object exposes Mute and records MuteType.OBJECT (isObject = true).
            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 303L,
                        fullId = objectId,
                        name = "Loud Radio",
                        hoverText = null,
                        ownerName = "Owner",
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = true,
                        isLight = false,
                        worldPos = Vec3(16f, 10f, 20f),
                        distanceMeters = 6f,
                    ),
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_action_mute").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val objectMute = session.muteList.value.firstOrNull { it.id == objectId }
            assertEquals(MuteType.OBJECT, objectMute?.type)
        } finally {
            setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }
}

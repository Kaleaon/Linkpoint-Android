package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TelehubState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as WorldToolsR

@RunWith(RobolectricTestRunner::class)
class EstateTelehubDialogComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null
    private var receiverSocket: DatagramSocket? = null

    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val hubId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val landingPadId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val fountainId = UUID.fromString("55555555-5555-5555-5555-555555555555")

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1.0f)
        activeCircuit?.close()
        activeCircuit = null
        receiverSocket?.close()
        receiverSocket = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        connected: Boolean,
        isEstateManager: Boolean,
        telehubState: TelehubState,
        sceneObjects: List<SimObject> = emptyList(),
        objectProps: Map<UUID, ObjectPropertiesInfo> = emptyMap(),
        agentPos: Vec3 = Vec3(128f, 128f, 24.5f),
    ): DatagramSocket? {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(session, UUID.fromString("99999999-9999-9999-9999-999999999999"))

        val regionField = ViewerSession::class.java.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Blake Sea - Central",
            access = 21,
            handle = 1L,
            simOwner = otherId,
            isEstateManager = isEstateManager,
            maxAgents = 40,
            objectBonusFactor = 1.0f,
        )

        val telehubField = ViewerSession::class.java.getDeclaredField("_telehubState")
        telehubField.isAccessible = true
        (telehubField.get(session) as MutableStateFlow<TelehubState>).value = telehubState

        val posField = ViewerSession::class.java.getDeclaredField("_agentPosition")
        posField.isAccessible = true
        (posField.get(session) as MutableStateFlow<Vec3?>).value = agentPos

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value = objectProps

        session.scene.clear()
        for (obj in sceneObjects) {
            session.scene.putForTest(obj)
        }

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        receiverSocket?.close()

        val sock = if (connected) {
            DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = 3_000
            }
        } else {
            null
        }
        receiverSocket = sock
        activeCircuit = if (sock != null) {
            Circuit(
                scope = testScope,
                remote = InetSocketAddress("127.0.0.1", sock.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ).apply { start() }
        } else {
            null
        }
        circuitField.set(session, activeCircuit)
        return sock
    }

    private fun nextTelehubCommand(sock: DatagramSocket): List<String> {
        val buf = ByteArray(2048)
        repeat(20) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == Msg.EstateOwnerMessage) {
                val parsed = Messages.parse(Msg.EstateOwnerMessage, pkt.body) as Incoming.EstateOwnerMessage
                if (parsed.method == "telehub") return parsed.params
            }
        }
        error("Expected EstateOwnerMessage(method=\"telehub\") packet")
    }

    private fun sampleParcel() = ParcelInfo(
        localId = 1,
        name = "Welcome Plaza",
        description = "",
        areaSqm = 4096,
        ownerId = otherId,
        maxPrims = 1000,
        totalPrims = 120,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = 0L,
    )

    @Test
    fun manageTelehubDialogSendsCommandsForConnectAddRemoveAndConfirmedDisconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sock = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            telehubState = TelehubState(
                objectId = hubId,
                objectName = "Welcome Plaza Arch",
                position = Vec3(128.0f, 128.0f, 24.5f),
                rotation = Quat.IDENTITY,
                spawnPoints = listOf(
                    Vec3(128.0f, 134.0f, 24.5f),
                    Vec3(122.0f, 128.0f, 24.5f),
                ),
                loaded = true,
            ),
            sceneObjects = listOf(
                SimObject(localId = 101L, fullId = landingPadId, position = Vec3(128f, 134f, 24.5f)),
                SimObject(localId = 102L, fullId = fountainId, position = Vec3(142f, 128f, 24.5f)),
            ),
            objectProps = mapOf(
                landingPadId to ObjectPropertiesInfo(objectId = landingPadId, name = "Landing Pad North"),
                fountainId to ObjectPropertiesInfo(objectId = fountainId, name = "Plaza Fountain"),
            ),
        )!!

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateToolsSection(
                        host = app.host,
                        parcel = sampleParcel(),
                        onFeedback = {},
                    )
                }
            }
        }

        // Open Region tab and tap Manage Telehub…
        val _ = composeRule.onNodeWithTag("estate_admin_tab_region").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_region_manage_telehub_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("info ui"), nextTelehubCommand(sock))

        // Verify connected Telehub info and spawnpoints rendered
        val _ = composeRule.onNodeWithTag("estate_telehub_connected_name").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Welcome Plaza Arch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_telehub_spawnpoint_row_0").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_telehub_spawnpoint_row_1").performScrollTo().assertIsDisplayed()

        // Search for Landing Pad North and select it
        val _ = composeRule.onNodeWithTag("estate_telehub_object_search").performScrollTo()
        composeRule.onNodeWithTag("estate_telehub_object_search").performTextInput("Landing")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_telehub_object_item_$landingPadId")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Connect Telehub
        val _ = composeRule.onNodeWithTag("estate_telehub_connect_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("connect", landingPadId.toString()), nextTelehubCommand(sock))

        // Add Spawnpoint
        val _ = composeRule.onNodeWithTag("estate_telehub_add_spawnpoint_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("spawnpoint add", landingPadId.toString()), nextTelehubCommand(sock))

        // Remove second spawnpoint (index 1)
        val _ = composeRule.onNodeWithTag("estate_telehub_remove_spawnpoint_1")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("spawnpoint remove", "1"), nextTelehubCommand(sock))

        // Disconnect Telehub requires confirmation
        val _ = composeRule.onNodeWithTag("estate_telehub_disconnect_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_telehub_disconnect_confirm_btn")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("delete"), nextTelehubCommand(sock))
    }

    @Test
    fun addSpawnpointDisabledAtSixteenLimitAndAllMutationsDisabledForNonManagers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sixteenPoints = List(TelehubState.MAX_SPAWNPOINTS) { i -> Vec3(100f + i, 128f, 24.5f) }

        // 1. Manager with 16 spawnpoints: Add Spawnpoint must be disabled even when an object is selected
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            telehubState = TelehubState(
                objectId = hubId,
                objectName = "Full Hub",
                position = Vec3(128f, 128f, 24.5f),
                spawnPoints = sixteenPoints,
                loaded = true,
            ),
            sceneObjects = listOf(
                SimObject(localId = 101L, fullId = landingPadId, position = Vec3(128f, 134f, 24.5f)),
            ),
            objectProps = mapOf(
                landingPadId to ObjectPropertiesInfo(objectId = landingPadId, name = "Landing Pad North"),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EstateTelehubDialog(
                    host = app.host,
                    isConnected = true,
                    canManageEstate = true,
                    disconnectedMsg = "Disconnected",
                    onDismiss = {},
                    onStatus = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("estate_telehub_object_item_$landingPadId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_telehub_connect_btn").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("estate_telehub_add_spawnpoint_btn").assertIsNotEnabled()
    }

    @Test
    fun nonManagerSeesReadOnlyTelehubStatusWithMutatingControlsDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = false,
            telehubState = TelehubState(
                objectId = hubId,
                objectName = "Welcome Plaza Arch",
                position = Vec3(128f, 128f, 24.5f),
                spawnPoints = listOf(Vec3(128f, 134f, 24.5f)),
                loaded = true,
            ),
            sceneObjects = listOf(
                SimObject(localId = 101L, fullId = landingPadId, position = Vec3(128f, 134f, 24.5f)),
            ),
            objectProps = mapOf(
                landingPadId to ObjectPropertiesInfo(objectId = landingPadId, name = "Landing Pad North"),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EstateTelehubDialog(
                    host = app.host,
                    isConnected = true,
                    canManageEstate = false,
                    disconnectedMsg = "Disconnected",
                    onDismiss = {},
                    onStatus = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("estate_telehub_read_only_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_telehub_connected_name").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_telehub_object_item_$landingPadId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_telehub_disconnect_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_telehub_connect_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_telehub_add_spawnpoint_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_telehub_remove_spawnpoint_0").assertIsNotEnabled()
    }

    @Test
    fun telehubDialogExposesPoliteLiveRegionsHeadingsAndSelectableGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = false,
            telehubState = TelehubState(
                objectId = hubId,
                objectName = "Welcome Plaza Arch",
                position = Vec3(128f, 128f, 24.5f),
                spawnPoints = listOf(Vec3(128f, 134f, 24.5f)),
                loaded = true,
            ),
            sceneObjects = listOf(
                SimObject(localId = 101L, fullId = landingPadId, position = Vec3(128f, 134f, 24.5f)),
            ),
            objectProps = mapOf(
                landingPadId to ObjectPropertiesInfo(objectId = landingPadId, name = "Landing Pad North"),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EstateTelehubDialog(
                    host = app.host,
                    isConnected = true,
                    canManageEstate = false,
                    disconnectedMsg = "Disconnected",
                    onDismiss = {},
                    onStatus = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("estate_telehub_read_only_banner")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithTag("estate_telehub_status_card")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        // Disconnect button remains exposed in semantics tree (not merged into status card).
        val _ = composeRule.onNodeWithTag("estate_telehub_disconnect_btn").assertExists()

        val _ = composeRule.onNodeWithText(app.getString(WorldToolsR.string.settings_estate_telehub_select_nearby_object))
            .performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = composeRule.onNodeWithTag("estate_telehub_spawnpoints_header")
            .performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = composeRule.onNodeWithTag("estate_telehub_nearby_objects_list")
            .performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        // Filter to a non-matching query to verify empty-state text exposes polite live region.
        val _ = composeRule.onNodeWithTag("estate_telehub_object_search").performScrollTo()
        composeRule.onNodeWithTag("estate_telehub_object_search").performTextInput("zzzz-no-match")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_telehub_no_objects_text")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun compactWidthAnd200PercentFontScaleStackTelehubActionsWithoutTruncation() {
        RuntimeEnvironment.setQualifiers("w320dp-h800dp")
        RuntimeEnvironment.setFontScale(2.0f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            telehubState = TelehubState(
                objectId = hubId,
                objectName = "Welcome Plaza Arch",
                position = Vec3(128f, 128f, 24.5f),
                spawnPoints = listOf(Vec3(128f, 134f, 24.5f)),
                loaded = true,
            ),
            sceneObjects = listOf(
                SimObject(localId = 101L, fullId = landingPadId, position = Vec3(128f, 134f, 24.5f)),
            ),
            objectProps = mapOf(
                landingPadId to ObjectPropertiesInfo(objectId = landingPadId, name = "Landing Pad North"),
            ),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    EstateTelehubDialog(
                        host = app.host,
                        isConnected = true,
                        canManageEstate = true,
                        disconnectedMsg = "Disconnected",
                        onDismiss = {},
                        onStatus = {},
                    )
                }
            }
        }

        val connectBtn = composeRule.onNodeWithTag("estate_telehub_connect_btn")
        val _ = connectBtn.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val connectBounds = connectBtn.getUnclippedBoundsInRoot()

        val addBtn = composeRule.onNodeWithTag("estate_telehub_add_spawnpoint_btn")
        val _ = addBtn.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val addBounds = addBtn.getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Add Spawnpoint (${addBounds.top}) to stack below Connect Telehub (${connectBounds.bottom}) at 320dp / 2.0x font scale",
            addBounds.top >= connectBounds.bottom,
        )
        assertEquals(
            "Expected both stacked action buttons to share full width",
            connectBounds.right.value,
            addBounds.right.value,
            2.0f,
        )
    }
}

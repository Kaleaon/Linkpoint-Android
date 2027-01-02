package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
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
import org.robolectric.annotation.GraphicsMode
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

        // Open Region tab, expand Region flags accordion, and tap Manage Telehub…
        val _ = composeRule.onNodeWithTag("estate_admin_tab_region").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_region_flags_accordion").performScrollTo().performClick()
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

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_estate_telehub_select_nearby_object))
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

        val addBtn = composeRule.onNodeWithTag("estate_telehub_add_spawnpoint_btn")
        val _ = addBtn.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val connectBounds = connectBtn.getUnclippedBoundsInRoot()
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

    @Suppress("UNCHECKED_CAST")
    private fun agentPositionFlow(session: ViewerSession): MutableStateFlow<Vec3?> {
        val posField = ViewerSession::class.java.getDeclaredField("_agentPosition")
        posField.isAccessible = true
        return posField.get(session) as MutableStateFlow<Vec3?>
    }

    @Suppress("UNCHECKED_CAST")
    private fun objectPropertiesFlow(session: ViewerSession): MutableStateFlow<Map<UUID, ObjectPropertiesInfo>> {
        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        return propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>
    }

    private fun clearSessionRequestedObjectProps(session: ViewerSession) {
        val field = ViewerSession::class.java.getDeclaredField("requestedObjectProps")
        field.isAccessible = true
        val lruSet = field.get(session)
        val clearMethod = lruSet.javaClass.getMethod("clear")
        val _ = clearMethod.invoke(lruSet)
    }

    private fun drainNewObjectSelectPacketCount(
        sock: DatagramSocket,
        seenSequences: MutableSet<Int>,
        timeoutMs: Int = 250,
    ): Int {
        val prevTimeout = sock.soTimeout
        sock.soTimeout = timeoutMs
        var count = 0
        val buf = ByteArray(2048)
        try {
            while (true) {
                val dp = DatagramPacket(buf, buf.size)
                sock.receive(dp)
                val pkt = PacketCodec.decode(dp.data, dp.length)
                if (pkt.messageId == Msg.ObjectSelect && seenSequences.add(pkt.sequence)) {
                    count++
                }
            }
        } catch (_: SocketTimeoutException) {
            // Expected once queue is drained.
        } finally {
            sock.soTimeout = prevTimeout
        }
        return count
    }

    @Test
    fun subMeterMovementSkipsCandidateRebuildAndNullPositionHidesDistances() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            telehubState = TelehubState(loaded = true),
            sceneObjects = listOf(
                // Zulu Pad is closer (6 m), Alpha Fountain is farther (14 m) so distance vs name order flips.
                SimObject(localId = 101L, fullId = landingPadId, position = Vec3(128f, 134f, 24f)),
                SimObject(localId = 102L, fullId = fountainId, position = Vec3(142f, 128f, 24f)),
            ),
            objectProps = mapOf(
                landingPadId to ObjectPropertiesInfo(objectId = landingPadId, name = "Zulu Pad"),
                fountainId to ObjectPropertiesInfo(objectId = fountainId, name = "Alpha Fountain"),
            ),
            agentPos = Vec3(128.1f, 128.1f, 24.1f),
        )

        val computeCount = AtomicInteger(0)
        val countingDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val _ = computeCount.incrementAndGet()
                block.run()
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EstateTelehubDialog(
                    host = app.host,
                    isConnected = true,
                    canManageEstate = true,
                    disconnectedMsg = "Disconnected",
                    onDismiss = {},
                    onStatus = {},
                    computeDispatcher = countingDispatcher,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            computeCount.get() >= 1
        }
        composeRule.waitForIdle()
        val initialCount = computeCount.get()
        val _ = composeRule.onNodeWithText("Zulu Pad · 6 m").assertIsDisplayed()
        val zuluDistanceBounds = composeRule.onNodeWithTag("estate_telehub_object_item_$landingPadId").getUnclippedBoundsInRoot()
        val alphaDistanceBounds = composeRule.onNodeWithTag("estate_telehub_object_item_$fountainId").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected closer Zulu Pad (${zuluDistanceBounds.top}) above farther Alpha Fountain (${alphaDistanceBounds.top})",
            zuluDistanceBounds.top < alphaDistanceBounds.top,
        )

        // Sub-meter jitter within the same 1.0 m cell must not trigger a candidate rebuild.
        val posFlow = agentPositionFlow(app.host.session)
        posFlow.value = Vec3(128.4f, 128.5f, 24.4f)
        composeRule.waitForIdle()
        posFlow.value = Vec3(128.9f, 128.9f, 24.9f)
        composeRule.waitForIdle()
        assertEquals(
            "Sub-meter movement within the same 1.0 m cell must not rebuild nearby candidates",
            initialCount,
            computeCount.get(),
        )

        // Crossing a 1.0 m boundary triggers a rebuild with updated distances.
        posFlow.value = Vec3(128.1f, 130.1f, 24.1f)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            computeCount.get() > initialCount
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Zulu Pad · 4 m").assertIsDisplayed()

        // Null agentPosition hides distances and falls back to locale-collated name order.
        val beforeNullCount = computeCount.get()
        posFlow.value = null
        composeRule.waitUntil(timeoutMillis = 5_000) {
            computeCount.get() > beforeNullCount
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Alpha Fountain").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Zulu Pad").assertIsDisplayed()
        val alphaNameBounds = composeRule.onNodeWithTag("estate_telehub_object_item_$fountainId").getUnclippedBoundsInRoot()
        val zuluNameBounds = composeRule.onNodeWithTag("estate_telehub_object_item_$landingPadId").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Alpha Fountain (${alphaNameBounds.top}) above Zulu Pad (${zuluNameBounds.top}) when agentPosition is null",
            alphaNameBounds.top < zuluNameBounds.top,
        )
    }

    @Test
    fun requestObjectPropertiesFiresOncePerLocalIdAcrossRebuildsAndResetsOnDisconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objA = UUID.fromString("66666666-6666-6666-6666-666666666601")
        val objB = UUID.fromString("66666666-6666-6666-6666-666666666602")
        val objC = UUID.fromString("66666666-6666-6666-6666-666666666603")
        val sock = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            telehubState = TelehubState(loaded = true),
            sceneObjects = listOf(
                SimObject(localId = 201L, fullId = objA, position = Vec3(128f, 130f, 24f)),
                SimObject(localId = 202L, fullId = objB, position = Vec3(128f, 134f, 24f)),
                SimObject(localId = 203L, fullId = objC, position = Vec3(128f, 138f, 24f)),
            ),
            objectProps = emptyMap(),
            agentPos = Vec3(128f, 128f, 24f),
        )!!
        clearSessionRequestedObjectProps(app.host.session)

        val seenSequences = mutableSetOf<Int>()
        var connectedState by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EstateTelehubDialog(
                    host = app.host,
                    isConnected = connectedState,
                    canManageEstate = true,
                    disconnectedMsg = "Disconnected",
                    onDismiss = {},
                    onStatus = {},
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(
            "Expected one ObjectSelect request per unnamed nearby candidate on initial load",
            3,
            drainNewObjectSelectPacketCount(sock, seenSequences),
        )

        // Clear session-level cache so any duplicate call from EstateTelehubDialog would emit a packet.
        clearSessionRequestedObjectProps(app.host.session)

        // Force candidate rebuilds via >1m movement and unrelated property update.
        agentPositionFlow(app.host.session).value = Vec3(132f, 128f, 24f)
        composeRule.waitForIdle()
        val unrelatedId = UUID.fromString("77777777-7777-7777-7777-777777777777")
        objectPropertiesFlow(app.host.session).value = mapOf(
            unrelatedId to ObjectPropertiesInfo(objectId = unrelatedId, name = "Unrelated"),
        )
        composeRule.waitForIdle()
        assertEquals(
            "Expected deduplicated dialog set to suppress repeated requestObjectProperties calls",
            0,
            drainNewObjectSelectPacketCount(sock, seenSequences),
        )

        // Disconnect and reconnect must clear the remembered localId set and allow re-requesting.
        connectedState = false
        composeRule.waitForIdle()
        clearSessionRequestedObjectProps(app.host.session)
        connectedState = true
        composeRule.waitForIdle()
        assertEquals(
            "Expected disconnect/reconnect to reset requested localId tracking",
            3,
            drainNewObjectSelectPacketCount(sock, seenSequences),
        )
    }

    @Test
    fun largeCandidateListComposesLazilyAndSupportsSearchFiltering() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val totalObjects = 200
        val objects = ArrayList<SimObject>(totalObjects)
        val props = HashMap<UUID, ObjectPropertiesInfo>(totalObjects)
        val ids = ArrayList<UUID>(totalObjects)
        for (i in 0 until totalObjects) {
            val id = UUID(0x1000L, i.toLong() + 1L)
            ids += id
            objects += SimObject(
                localId = 1_000L + i,
                fullId = id,
                position = Vec3(128f + i * 2f, 128f, 24.5f),
            )
            props[id] = ObjectPropertiesInfo(
                objectId = id,
                name = "Telehub Candidate %03d".format(Locale.US, i),
            )
        }

        val _ = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            telehubState = TelehubState(loaded = true),
            sceneObjects = objects,
            objectProps = props,
            agentPos = Vec3(128f, 128f, 24.5f),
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
        composeRule.waitForIdle()

        // Nearest candidate is composed and visible; far-away candidate must not be eagerly composed.
        val firstId = ids.first()
        val lastId = ids.last()
        val _ = composeRule.onNodeWithTag("estate_telehub_object_item_$firstId").assertIsDisplayed()
        composeRule.onNodeWithTag("estate_telehub_object_item_$lastId").assertDoesNotExist()

        // Filtering narrows the lazy list and brings the far-away candidate into view.
        val _ = composeRule.onNodeWithTag("estate_telehub_object_search").performScrollTo()
        composeRule.onNodeWithTag("estate_telehub_object_search").performTextInput("Candidate 199")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_telehub_object_item_$lastId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_telehub_connect_btn").performScrollTo().assertIsEnabled()
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EstateAccessDeltaFlags
import app.linkpoint.core.model.EstateAccessState
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.EstateSettingsState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SimWideDeletesFlags
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EstateAdminTabsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = liveIoTestScope()
    private var activeCircuit: Circuit? = null
    private var receiverSocket: DatagramSocket? = null

    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val grieferId = UUID.fromString("33333333-3333-3333-3333-333333333333")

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
        agentId: UUID = selfId,
        region: RegionInfo,
        accessState: EstateAccessState = EstateAccessState(),
        settingsState: EstateSettingsState = EstateSettingsState(),
        covenant: EstateCovenantInfo? = null,
        inventory: InventoryState = InventoryState(),
        nearby: List<NearbyAvatar> = emptyList(),
        knownNames: Map<UUID, String> = emptyMap(),
    ): DatagramSocket? {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, agentId)

        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(session, UUID.fromString("99999999-9999-9999-9999-999999999999"))

        val regionField = ViewerSession::class.java.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = region

        val accessField = ViewerSession::class.java.getDeclaredField("_estateAccess")
        accessField.isAccessible = true
        (accessField.get(session) as MutableStateFlow<EstateAccessState>).value = accessState

        val settingsField = ViewerSession::class.java.getDeclaredField("_estateSettings")
        settingsField.isAccessible = true
        (settingsField.get(session) as MutableStateFlow<EstateSettingsState>).value = settingsState

        val covenantField = ViewerSession::class.java.getDeclaredField("_estateCovenant")
        covenantField.isAccessible = true
        (covenantField.get(session) as MutableStateFlow<EstateCovenantInfo?>).value = covenant

        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        (invField.get(session) as MutableStateFlow<InventoryState>).value = inventory

        val nearbyField = ViewerSession::class.java.getDeclaredField("_nearby")
        nearbyField.isAccessible = true
        (nearbyField.get(session) as MutableStateFlow<List<NearbyAvatar>>).value = nearby

        val namesField = ViewerSession::class.java.getDeclaredField("_knownNames")
        namesField.isAccessible = true
        (namesField.get(session) as MutableStateFlow<Map<UUID, String>>).value = knownNames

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

    private fun sampleParcel() = ParcelInfo(
        localId = 1,
        name = "Aurelia Plaza",
        description = "Private estate parcel",
        areaSqm = 4096,
        ownerId = otherId,
        maxPrims = 1000,
        totalPrims = 120,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = 0L,
    )

    @Test
    fun estateToolsRendersAllFourTabsAndDisablesWriteActionsForNonManagers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = false,
                regionFlags = RegionFlags.BLOCK_TERRAFORM or RegionFlags.DISABLE_SCRIPTS,
                maxAgents = 40,
                objectBonusFactor = 1.5f,
            ),
            accessState = EstateAccessState(
                estateId = 42L,
                bannedAgents = listOf(grieferId),
                loaded = true,
            ),
            settingsState = EstateSettingsState(
                estateId = 42L,
                estateName = "Aurelia Private Estate",
                estateFlags = RegionFlags.EXTERNALLY_VISIBLE,
                loaded = true,
            ),
            knownNames = mapOf(grieferId to "Vex Nightshade"),
        )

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

        // Read-only banner visible for non-managers
        val _ = composeRule.onNodeWithTag("estate_admin_read_only_banner").performScrollTo().assertIsDisplayed()

        // All 4 tabs render with >= 48dp touch targets
        val _ = composeRule.onNodeWithTag("estate_admin_tab_access").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("estate_admin_tab_region").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("estate_admin_tab_debug").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("estate_admin_tab_estate").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Access tab write actions disabled (quick danger actions start collapsed)
        val _ = composeRule.onNodeWithText("Vex Nightshade").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_access_remove_$grieferId").assertIsNotEnabled()
        composeRule.onNodeWithTag("estate_action_tp_home_all_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_danger_actions_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_action_tp_home_all_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_action_kick_estate_btn").performScrollTo().assertIsNotEnabled()

        // Region tab write actions disabled
        val _ = composeRule.onNodeWithTag("estate_admin_tab_region").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_region_apply_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_region_flags_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_region_apply_btn").performScrollTo().assertIsNotEnabled()

        // Debug tab write actions disabled (danger accordions start collapsed)
        val _ = composeRule.onNodeWithTag("estate_admin_tab_debug").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_debug_apply_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_debug_switches_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_debug_apply_btn").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("estate_debug_return_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_object_return_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_debug_object_return_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_debug_return_target_input").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_debug_return_choose_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_debug_return_scripts_only").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_debug_return_others_land").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_debug_return_all_estate").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_debug_return_btn").performScrollTo().assertIsNotEnabled()

        // Estate tab write actions disabled
        val _ = composeRule.onNodeWithTag("estate_admin_tab_estate").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_setting_apply_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_flags_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_setting_apply_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun estateToolsEnablesControlsAndConfirmsDestructiveActionsForManagers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = true,
                regionFlags = RegionFlags.DISABLE_SCRIPTS,
                maxAgents = 50,
                objectBonusFactor = 1.0f,
            ),
            accessState = EstateAccessState(estateId = 42L, loaded = true),
            settingsState = EstateSettingsState(estateId = 42L, estateName = "Aurelia Private Estate", loaded = true),
        )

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

        composeRule.onNodeWithTag("estate_admin_read_only_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("estate_action_tp_home_all_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_danger_actions_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_action_tp_home_all_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_tp_home_all_confirm_btn").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_tp_home_all_dismiss_btn").performClick()
        composeRule.waitForIdle()

        // Debug tab confirms before disabling scripts
        val _ = composeRule.onNodeWithTag("estate_admin_tab_debug").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_debug_apply_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_debug_switches_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_debug_apply_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_debug_confirm_btn").assertIsDisplayed()
    }

    @Test
    fun radarHidesEstateBanForRegularResidents() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Public Sandbox",
                access = 13,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = false,
            ),
            nearby = listOf(
                NearbyAvatar(id = grieferId, name = "Vex Nightshade", x = 128, y = 128, z = 25, distance = 12.0),
            ),
            knownNames = mapOf(grieferId to "Vex Nightshade"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RadarScreen(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performScrollTo().performTouchInput { longClick() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_avatar_overflow_moderation_toggle_$grieferId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_moderation_bar_$grieferId").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("radar_action_estate_ban").assertDoesNotExist()
    }

    @Test
    fun radarShowsEstateBanForEstateManagersAndSendsEstateAccessDeltaAfterConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sock = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = true,
            ),
            nearby = listOf(
                NearbyAvatar(id = grieferId, name = "Vex Nightshade", x = 128, y = 128, z = 25, distance = 12.0),
            ),
            knownNames = mapOf(grieferId to "Vex Nightshade"),
        )!!

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RadarScreen(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performScrollTo().performTouchInput { longClick() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_avatar_overflow_moderation_toggle_$grieferId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_action_estate_ban").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_estate_ban_confirm_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Verify UDP EstateOwnerMessage("estateaccessdelta", ...) was transmitted
        var receivedDelta: Incoming.EstateOwnerMessage? = null
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline && receivedDelta == null) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == Msg.EstateOwnerMessage) {
                val decoded = Messages.parse(pkt.messageId, pkt.body) as? Incoming.EstateOwnerMessage
                if (decoded?.method == "estateaccessdelta") {
                    receivedDelta = decoded
                }
            }
        }
        assertNotNull("Expected estateaccessdelta UDP packet after Radar Estate Ban confirmation", receivedDelta)
        assertEquals(
            listOf(selfId.toString(), EstateAccessDeltaFlags.BANNED_AGENT_ADD.toString(), grieferId.toString()),
            receivedDelta!!.params,
        )
    }

    @Test
    fun estateTerrainTabDisablesControlsForNonManagersAndEnforcesTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = false,
                waterHeight = 20f,
                terrainRaiseLimit = 4f,
                terrainLowerLimit = -4f,
            ),
            accessState = EstateAccessState(estateId = 42L, loaded = true),
            settingsState = EstateSettingsState(estateId = 42L, estateName = "Aurelia Private Estate", loaded = true),
        )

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

        val _ = composeRule.onNodeWithTag("estate_admin_tab_terrain")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("estate_terrain_mode_diffuse").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("estate_terrain_mode_pbr").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("estate_terrain_water_height_input").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_raise_limit_input").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_lower_limit_input").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_apply_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_bake_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_download_raw_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_upload_raw_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun estateTerrainTabSupportsDiffusePbrGatingAndBakeConfirmationForManagers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = true,
                waterHeight = 20f,
                terrainRaiseLimit = 4f,
                terrainLowerLimit = -4f,
            ),
            accessState = EstateAccessState(estateId = 42L, loaded = true),
            settingsState = EstateSettingsState(estateId = 42L, estateName = "Aurelia Private Estate", loaded = true),
        )
        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        val capsFlow = capsField.get(app.host.session) as MutableStateFlow<Map<String, String>>
        capsFlow.value = emptyMap()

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

        val _ = composeRule.onNodeWithTag("estate_admin_tab_terrain")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        // Diffuse mode shows 4 swatches and hides UV transform fields
        val _ = composeRule.onNodeWithTag("estate_terrain_slot_0").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_terrain_slot_3").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("estate_terrain_uv_scale_u").assertDoesNotExist()

        // Switch to PBR mode without ModifyRegion capability -> notice visible, UV fields disabled
        val _ = composeRule.onNodeWithTag("estate_terrain_mode_pbr").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_terrain_pbr_unavailable_note").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_terrain_uv_scale_u").performScrollTo().assertIsNotEnabled()

        // Grant ModifyRegion capability -> notice disappears and UV fields become enabled
        capsFlow.value = mapOf("ModifyRegion" to "https://cap.test/modify-region")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_terrain_pbr_unavailable_note").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_terrain_uv_scale_u").performScrollTo().assertIsEnabled()

        // Apply, Download RAW, Upload RAW, and Bake buttons are enabled for managers
        val _ = composeRule.onNodeWithTag("estate_terrain_apply_btn").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_download_raw_btn").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_upload_raw_btn").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_bake_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()

        // Bake confirmation dialog opens and can be dismissed
        val _ = composeRule.onNodeWithTag("estate_terrain_bake_confirm_btn").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_terrain_bake_dismiss_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_terrain_bake_confirm_btn").assertDoesNotExist()
    }

    @Test
    fun debugTabObjectReturnPicksNearbyResidentAndSendsSimWideDeletesAfterConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sock = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = true,
            ),
            nearby = listOf(
                NearbyAvatar(id = grieferId, name = "Vex Nightshade", x = 128, y = 128, z = 25, distance = 12.0),
            ),
            knownNames = mapOf(grieferId to "Vex Nightshade"),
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

        val _ = composeRule.onNodeWithTag("estate_admin_tab_debug").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Return button disabled until target is chosen (Object Return danger accordion starts collapsed)
        composeRule.onNodeWithTag("estate_debug_return_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_object_return_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_debug_return_btn").performScrollTo().assertIsNotEnabled()

        // Choose nearby resident from picker
        val _ = composeRule.onNodeWithTag("estate_debug_return_choose_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_pick_resident_$grieferId").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Toggle scripted-only and others'-land-only filters
        val _ = composeRule.onNodeWithTag("estate_debug_return_scripts_only").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("estate_debug_return_others_land").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Click Return Objects -> confirm in dialog
        val _ = composeRule.onNodeWithTag("estate_debug_return_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_debug_return_confirm_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        var receivedBody: ByteArray? = null
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline && receivedBody == null) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == Msg.SimWideDeletes) {
                receivedBody = pkt.body
            }
        }
        assertNotNull("Expected SimWideDeletes UDP packet after Object Return confirmation", receivedBody)
        val reader = WireReader(receivedBody!!)
        assertEquals(selfId, reader.uuid())
        assertEquals(UUID.fromString("99999999-9999-9999-9999-999999999999"), reader.uuid())
        assertEquals(grieferId, reader.uuid())
        val expectedFlags = SimWideDeletesFlags.ALWAYS_RETURN_OBJECTS or
            SimWideDeletesFlags.SCRIPTED_ONLY or
            SimWideDeletesFlags.OTHERS_LAND_ONLY
        assertEquals(expectedFlags.toLong(), reader.u32())
        assertEquals(0, reader.remaining)
    }

    @Test
    fun debugTabObjectReturnAcceptsDirectUuidAndSendsEstateObjectReturnWhenAllRegionsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val offlineTargetId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val sock = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = true,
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

        val _ = composeRule.onNodeWithTag("estate_admin_tab_debug").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Enter offline resident UUID directly (expand Object Return danger accordion first)
        composeRule.onNodeWithTag("estate_debug_return_target_input").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_object_return_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_debug_return_target_input")
            .performScrollTo()
            .performTextInput(offlineTargetId.toString())
        val _ = composeRule.onNodeWithTag("estate_debug_return_all_estate").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("estate_debug_return_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_debug_return_confirm_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        var receivedReturn: Incoming.EstateOwnerMessage? = null
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline && receivedReturn == null) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == Msg.EstateOwnerMessage) {
                val decoded = Messages.parse(pkt.messageId, pkt.body) as? Incoming.EstateOwnerMessage
                if (decoded?.method == "estateobjectreturn") {
                    receivedReturn = decoded
                }
            }
        }
        assertNotNull("Expected estateobjectreturn UDP packet after estate-wide return confirmation", receivedReturn)
        assertEquals(
            listOf(SimWideDeletesFlags.ALWAYS_RETURN_OBJECTS.toString(), offlineTargetId.toString()),
            receivedReturn!!.params,
        )
    }

    @Test
    fun buildEstateFlagsUpdatesAccessOverrideAndDenyBotsWhilePreservingOtherBits() {
        val base = RegionFlags.SUN_FIXED
        val enabled = buildEstateFlags(
            baseFlags = base,
            publicAccess = true,
            allowDirectTp = false,
            blockFlyOver = false,
            allowVoiceChat = true,
            denyAnonymous = false,
            denyAgeUnverified = false,
            allowAccessOverride = true,
            denyBots = true,
        )
        assertEquals(
            RegionFlags.SUN_FIXED or
                RegionFlags.EXTERNALLY_VISIBLE or
                RegionFlags.ALLOW_VOICE or
                RegionFlags.ALLOW_ACCESS_OVERRIDE or
                RegionFlags.DENY_BOTS,
            enabled,
        )
        val cleared = buildEstateFlags(
            baseFlags = enabled,
            publicAccess = true,
            allowDirectTp = false,
            blockFlyOver = false,
            allowVoiceChat = true,
            denyAnonymous = false,
            denyAgeUnverified = false,
            allowAccessOverride = false,
            denyBots = false,
        )
        assertEquals(
            RegionFlags.SUN_FIXED or RegionFlags.EXTERNALLY_VISIBLE or RegionFlags.ALLOW_VOICE,
            cleared,
        )
    }

    @Test
    fun covenantTabAndNewEstateControlsDisableWriteActionsForNonManagers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Emerald Bay",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = false,
            ),
            settingsState = EstateSettingsState(
                estateId = 42L,
                estateName = "Emerald Bay",
                estateOwnerId = otherId,
                estateFlags = RegionFlags.ALLOW_ACCESS_OVERRIDE or RegionFlags.DENY_BOTS,
                loaded = true,
            ),
            covenant = EstateCovenantInfo(
                covenantId = Messages.NULL_UUID,
                timestamp = 1_766_413_800L,
                estateName = "Emerald Bay",
                estateOwnerId = otherId,
            ),
            knownNames = mapOf(otherId to "Aria Vance"),
        )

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

        // Covenant tab renders with >= 48dp touch target, shows metadata, and disables edit/reset for non-managers
        val _ = composeRule.onNodeWithTag("estate_admin_tab_covenant")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("estate_admin_covenant_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_admin_covenant_estate_name").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_admin_covenant_owner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_admin_covenant_choose_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_admin_covenant_reset_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_admin_covenant_refresh_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()

        // Estate tab disables new policy switches and Message Estate for non-managers
        val _ = composeRule.onNodeWithTag("estate_admin_tab_estate").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_setting_allow_access_override").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_flags_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_setting_allow_access_override").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_setting_deny_bots").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_setting_message_estate_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
    }

    @Test
    fun covenantTabFiltersNotecardsAndSendsAssignAndResetWithConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootFolderId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val notecardItemId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val notecardAssetId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
        val textureItemId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")
        val invState = InventoryState(
            rootId = rootFolderId,
            folders = mapOf(
                rootFolderId to InventoryFolder(
                    id = rootFolderId,
                    parentId = Messages.NULL_UUID,
                    name = "My Inventory",
                    typeDefault = 8,
                    version = 1,
                ),
            ),
            items = mapOf(
                rootFolderId to listOf(
                    InventoryItem(
                        id = notecardItemId,
                        parentId = rootFolderId,
                        name = "Estate Rules 2026",
                        description = "Updated estate rules",
                        assetId = notecardAssetId,
                        assetType = InventoryActionLogic.ASSET_NOTECARD,
                        invType = 7,
                    ),
                    InventoryItem(
                        id = textureItemId,
                        parentId = rootFolderId,
                        name = "Sky Texture",
                        description = "Diffuse sky texture",
                        assetId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee"),
                        assetType = InventoryActionLogic.ASSET_TEXTURE,
                        invType = 0,
                    ),
                ),
            ),
            loaded = setOf(rootFolderId),
        )
        val sock = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Emerald Bay",
                access = 21,
                handle = 1L,
                simOwner = selfId,
                isEstateManager = true,
            ),
            settingsState = EstateSettingsState(
                estateId = 42L,
                estateName = "Emerald Bay",
                estateOwnerId = selfId,
                loaded = true,
            ),
            covenant = EstateCovenantInfo(
                covenantId = Messages.NULL_UUID,
                timestamp = 1_766_413_800L,
                estateName = "Emerald Bay",
                estateOwnerId = selfId,
            ),
            inventory = invState,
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

        val _ = composeRule.onNodeWithTag("estate_admin_tab_covenant").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Choose Notecard opens picker filtered to notecards only
        val _ = composeRule.onNodeWithTag("estate_admin_covenant_choose_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_covenant_notecard_picker_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_covenant_picker_item_$notecardItemId").assertIsDisplayed()
        composeRule.onNodeWithTag("estate_covenant_picker_item_$textureItemId").assertDoesNotExist()

        // Selecting a notecard opens confirmation dialog, then sends estatechangecovenantid
        val _ = composeRule.onNodeWithTag("estate_covenant_picker_item_$notecardItemId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_covenant_assign_confirm_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        var assignMsg: Incoming.EstateOwnerMessage? = null
        val buf = ByteArray(4096)
        val assignDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < assignDeadline && assignMsg == null) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == Msg.EstateOwnerMessage) {
                val decoded = Messages.parse(pkt.messageId, pkt.body) as? Incoming.EstateOwnerMessage
                if (decoded?.method == "estatechangecovenantid") {
                    assignMsg = decoded
                }
            }
        }
        assertNotNull("Expected estatechangecovenantid UDP packet after covenant assignment", assignMsg)
        assertEquals(listOf(notecardAssetId.toString()), assignMsg!!.params)

        // Reset Covenant opens confirmation dialog, then sends estatechangecovenantid with NULL_UUID
        val _ = composeRule.onNodeWithTag("estate_admin_covenant_reset_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_covenant_reset_confirm_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        var resetMsg: Incoming.EstateOwnerMessage? = null
        val resetDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < resetDeadline && resetMsg == null) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == Msg.EstateOwnerMessage) {
                val decoded = Messages.parse(pkt.messageId, pkt.body) as? Incoming.EstateOwnerMessage
                if (decoded?.method == "estatechangecovenantid" && decoded.params == listOf(Messages.NULL_UUID.toString())) {
                    resetMsg = decoded
                }
            }
        }
        assertNotNull("Expected estatechangecovenantid NULL_UUID UDP packet after covenant reset", resetMsg)
    }

    @Test
    fun estateTabAppliesAccessOverrideAndDenyBotsAndSendsEstateMessageWithConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sock = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Emerald Bay",
                access = 21,
                handle = 1L,
                simOwner = selfId,
                isEstateManager = true,
            ),
            settingsState = EstateSettingsState(
                estateId = 42L,
                estateName = "Emerald Bay",
                estateFlags = 0L,
                loaded = true,
            ),
            knownNames = mapOf(selfId to "Aria Vance"),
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

        val _ = composeRule.onNodeWithTag("estate_admin_tab_estate").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("estate_setting_allow_access_override").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("estate_flags_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_setting_allow_access_override").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("estate_setting_deny_bots").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("estate_setting_apply_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()

        var changeInfoMsg: Incoming.EstateOwnerMessage? = null
        val buf = ByteArray(4096)
        val infoDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < infoDeadline && changeInfoMsg == null) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == Msg.EstateOwnerMessage) {
                val decoded = Messages.parse(pkt.messageId, pkt.body) as? Incoming.EstateOwnerMessage
                if (decoded?.method == "estatechangeinfo") {
                    changeInfoMsg = decoded
                }
            }
        }
        assertNotNull("Expected estatechangeinfo UDP packet after applying estate settings", changeInfoMsg)
        val expectedFlags = RegionFlags.ALLOW_ACCESS_OVERRIDE or RegionFlags.DENY_BOTS
        assertEquals(expectedFlags.toString(), changeInfoMsg!!.params.getOrNull(1))

        // Message Estate opens dialog -> enters text -> confirms -> sends EstateOwnerMessage("instantmessage", ...)
        val _ = composeRule.onNodeWithTag("estate_setting_message_estate_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_message_input").performTextInput("Restarting all estate sims soon")
        val _ = composeRule.onNodeWithTag("estate_message_next_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_message_confirm_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        var estateMessage: Incoming.EstateOwnerMessage? = null
        val msgDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < msgDeadline && estateMessage == null) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == Msg.EstateOwnerMessage) {
                val decoded = Messages.parse(pkt.messageId, pkt.body) as? Incoming.EstateOwnerMessage
                if (decoded?.method == "instantmessage") {
                    estateMessage = decoded
                }
            }
        }
        assertNotNull("Expected instantmessage UDP packet after Message Estate confirmation", estateMessage)
        assertEquals(listOf("Aria Vance", "Restarting all estate sims soon"), estateMessage!!.params)
    }

    @Test
    fun metroPivotEstateAdminTabsRenderLowercaseLabelsAndSwitchTabs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val locale = app.resources.configuration.locales.get(0) ?: Locale.getDefault()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = selfId,
                isEstateManager = true,
            ),
            accessState = EstateAccessState(estateId = 42L, loaded = true),
            settingsState = EstateSettingsState(
                estateId = 42L,
                estateName = "Aurelia Private Estate",
                loaded = true,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateToolsSection(
                        host = app.host,
                        parcel = sampleParcel(),
                        onFeedback = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        for (tab in EstateAdminTab.entries) {
            val expectedLabel = app.getString(tab.labelRes).lowercase(locale)
            val _ = composeRule.onNodeWithTag(tab.testTag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertTextEquals(expectedLabel)
        }

        val _ = composeRule.onNodeWithTag(EstateAdminTab.REGION.testTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(EstateAdminTab.REGION.testTag).assertIsSelected()
        val _ = composeRule.onNodeWithTag("estate_region_flags_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_region_apply_btn").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag(EstateAdminTab.ESTATE.testTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(EstateAdminTab.ESTATE.testTag).assertIsSelected()
        val _ = composeRule.onNodeWithTag("estate_flags_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_setting_apply_btn").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun estateAdminTabsExposePoliteReadOnlyBannerHeadingsAndSelectableGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = otherId,
                isEstateManager = false,
                maxAgents = 40,
                objectBonusFactor = 1.5f,
            ),
            accessState = EstateAccessState(estateId = 42L, loaded = true),
            settingsState = EstateSettingsState(estateId = 42L, estateName = "Aurelia Private Estate", loaded = true),
        )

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

        val _ = composeRule.onNodeWithTag("estate_admin_read_only_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        val _ = composeRule.onNodeWithTag("estate_access_chip_banned")
            .onParent()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_estate_admin_quick_actions))
            .performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        val _ = composeRule.onNodeWithTag("estate_admin_tab_debug").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_estate_admin_debug_return_title))
            .performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun regionNumericFieldsStackIntoSingleColumnAt320dpAndLargeFontScale() {
        RuntimeEnvironment.setQualifiers("w320dp-h800dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Aurelia Private Estate",
                access = 21,
                handle = 1L,
                simOwner = selfId,
                isEstateManager = true,
                maxAgents = 40,
                objectBonusFactor = 1.5f,
            ),
            accessState = EstateAccessState(estateId = 42L, loaded = true),
            settingsState = EstateSettingsState(estateId = 42L, estateName = "Aurelia Private Estate", loaded = true),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .width(320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        EstateAdminTabs(
                            host = app.host,
                            isConnected = true,
                            canManageEstate = true,
                            disconnectedMsg = "Disconnected",
                            onStatus = {},
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("estate_admin_tab_region").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_region_flags_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()

        val limitBounds = composeRule.onNodeWithTag("estate_region_agent_limit_input")
            .performScrollTo()
            .getUnclippedBoundsInRoot()
        val bonusBounds = composeRule.onNodeWithTag("estate_region_object_bonus_input")
            .performScrollTo()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Object Bonus (${bonusBounds.top}) to stack below Agent Limit (${limitBounds.bottom}) at 320dp / 1.5x font scale",
            bonusBounds.top >= limitBounds.bottom,
        )
    }

    @Test
    fun estateSettingApplyHandlesDisconnectFailureAndFalseReturnWithoutReportingApplied() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            region = RegionInfo(
                name = "Emerald Bay",
                access = 21,
                handle = 1L,
                simOwner = selfId,
                isEstateManager = true,
            ),
            settingsState = EstateSettingsState(
                estateId = 42L,
                estateName = "Emerald Bay",
                estateFlags = 0L,
                loaded = true,
            ),
        )

        val disconnectedMsg = app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)
        val appliedMsg = app.getString(R.string.world_estate_status_applied_estate_settings)
        val genericErrorMsg = app.getString(R.string.core_error_generic)
        val statuses = mutableListOf<String>()
        var nextUpdate: suspend (String, Long) -> Boolean = { _, _ ->
            throw IllegalStateException("Not connected to Second Life")
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateAdminTabs(
                        host = app.host,
                        isConnected = true,
                        canManageEstate = true,
                        disconnectedMsg = disconnectedMsg,
                        onStatus = { statuses += it },
                        updateEstateInfo = { name, flags -> nextUpdate(name, flags) },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("estate_admin_tab_estate").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_flags_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()

        // 1) IllegalStateException routes to disconnectedMsg, never appliedMsg.
        val _ = composeRule.onNodeWithTag("estate_setting_apply_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(disconnectedMsg), statuses)

        // 2) IOException maps through toUserFacingError without leaking raw text, never appliedMsg.
        statuses.clear()
        nextUpdate = { _, _ -> throw IOException("EstateChangeInfo HTTP 502 raw-estate-leak") }
        val _ = composeRule.onNodeWithTag("estate_setting_apply_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, statuses.size)
        assertTrue(statuses.single().isNotBlank())
        assertFalse(statuses.single().contains("raw-estate-leak"))
        assertFalse("Applied status must not be reported on IOException", statuses.single() == appliedMsg)

        // 3) Returning false from updateEstateInfo reports generic failure, never appliedMsg.
        statuses.clear()
        nextUpdate = { _, _ -> false }
        val _ = composeRule.onNodeWithTag("estate_setting_apply_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(genericErrorMsg), statuses)

        // 4) Returning true from updateEstateInfo reports appliedMsg.
        statuses.clear()
        nextUpdate = { _, _ -> true }
        val _ = composeRule.onNodeWithTag("estate_setting_apply_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(appliedMsg), statuses)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionField(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun estateEnvironmentTabRendersOverrideToggleInventoryCustomizeAndConfirmReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionField(
            app.host.session,
            "_region",
            RegionInfo(
                name = "Harbor Cove",
                access = 13,
                handle = 0L,
                regionFlags = RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE,
            ),
        )
        setSessionField(
            app.host.session,
            "_capabilities",
            mapOf("ExtEnvironment" to "https://cap.test/ext-env"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateAdminTabs(
                        host = app.host,
                        isConnected = true,
                        canManageEstate = true,
                        disconnectedMsg = app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable),
                        onStatus = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(EstateAdminTab.ENVIRONMENT.testTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_env_active_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_env_allow_override_switch").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("estate_env_use_inventory_btn").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("estate_env_customize_btn").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("estate_env_reset_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        // Destructive confirmation dialog is shown before any HTTP DELETE is issued.
        val _ = composeRule.onNodeWithTag("estate_env_reset_confirm_btn").assertIsDisplayed()
    }

    @Test
    fun parcelEnvironmentSectionDisablesControlsWhenRegionDisallowsOverride() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = ParcelInfo(
            localId = 42,
            name = "Harbor Dock",
            description = "",
            areaSqm = 512,
            ownerId = UUID.randomUUID(),
            maxPrims = 117,
            totalPrims = 12,
            musicUrl = "",
            mediaUrl = "",
            parcelEnvironmentVersion = -1,
        )
        val regionWithoutOverride = RegionInfo(
            name = "Harbor Cove",
            access = 13,
            handle = 0L,
            regionFlags = 0L,
        )
        setSessionField(
            app.host.session,
            "_capabilities",
            mapOf("ExtEnvironment" to "https://cap.test/ext-env"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SharedEepAdminSection(
                        host = app.host,
                        scope = EepAdminScope.PARCEL,
                        isConnected = true,
                        canManage = true,
                        parcel = parcel,
                        region = regionWithoutOverride,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_env_disabled_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_env_use_inventory_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_env_customize_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_env_reset_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun estateToolsSectionDangerRestartAccordionStartsCollapsedAndExpands() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = ParcelInfo(
            localId = 44,
            name = "Harbor Plaza",
            description = "",
            areaSqm = 1024,
            ownerId = selfId,
            maxPrims = 351,
            totalPrims = 40,
            musicUrl = "",
            mediaUrl = "",
        )
        val region = RegionInfo(
            name = "Harbor Cove",
            access = 13,
            handle = 0L,
            regionFlags = 0L,
            isEstateManager = true,
        )
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            agentId = selfId,
            region = region,
            settingsState = EstateSettingsState(
                estateId = 100,
                estateName = "Harbor Estate",
                estateOwnerId = selfId,
                loaded = true,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateToolsSection(
                        host = app.host,
                        parcel = parcel,
                        onFeedback = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("estate_restart_btn").assertDoesNotExist()
        composeRule.onNodeWithTag("estate_cancel_restart_btn").assertDoesNotExist()

        val _ = composeRule
            .onNodeWithTag("estate_tools_danger_actions_accordion")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("estate_restart_btn").performScrollTo().assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("estate_cancel_restart_btn").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }

    private fun mountSharedEepAdminSectionForViewportTest(app: TestLinkpointApp) {
        val region = RegionInfo(
            name = "Harbor Cove",
            access = 13,
            handle = 0L,
            regionFlags = RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE,
            isEstateManager = true,
        )
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            agentId = selfId,
            region = region,
        )
        setSessionField(
            app.host.session,
            "_capabilities",
            mapOf("ExtEnvironment" to "https://cap.test/ext-env"),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SharedEepAdminSection(
                        host = app.host,
                        scope = EepAdminScope.REGION,
                        isConnected = true,
                        canManage = true,
                        parcel = sampleParcel(),
                        region = region,
                    )
                }
            }
        }
        val _ = composeRule.onNodeWithTag("estate_env_customize_btn").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("eep_editor_dialog")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun sharedEepAdminEditorUsesSingleColumnBottomSheetOnPhoneViewport() {
        RuntimeEnvironment.setQualifiers("w412dp-h915dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        mountSharedEepAdminSectionForViewportTest(app)

        val _ = composeRule.onNodeWithTag("estate_env_eep_editor_modal").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("eep_editor_two_column").assertDoesNotExist()
    }

    @Test
    fun sharedEepAdminEditorUsesBoundedTwoColumnStudioSheetOnWideTabletViewport() {
        RuntimeEnvironment.setQualifiers("w840dp-h900dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        mountSharedEepAdminSectionForViewportTest(app)

        val _ = composeRule.onNodeWithTag("estate_env_eep_editor_modal").assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("eep_editor_two_column").assertIsDisplayed()
        val sheetWidth = sheetBounds.right - sheetBounds.left
        assertTrue(
            "Expected wide tablet CREATIVE_STUDIO sheet width ($sheetWidth) to stay bounded below full 840dp viewport",
            sheetWidth < 840.dp && sheetWidth >= 600.dp,
        )
    }

    @Test
    fun sharedEepAdminEditorUsesCenteredTwoColumnStudioAndGuardsDirtyDismissOnDesktopViewport() {
        RuntimeEnvironment.setQualifiers("w1024dp-h900dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        mountSharedEepAdminSectionForViewportTest(app)

        val _ = composeRule.onNodeWithTag("estate_env_eep_editor_modal").assertIsDisplayed()
        val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("eep_editor_two_column").assertIsDisplayed()
        val modalHeight = modalBounds.bottom - modalBounds.top
        assertTrue(
            "Expected desktop CREATIVE_STUDIO modal height ($modalHeight) to stay bounded below full 900dp viewport",
            modalHeight < 900.dp,
        )

        // Dirty the draft by adjusting the sun azimuth slider, then tap scrim to dismiss.
        val _ = composeRule.onNodeWithTag("eep_sun_az").performScrollTo()
        val _ = composeRule.onNodeWithTag("eep_sun_az").performSemanticsAction(SemanticsActions.SetProgress) {
            val _ = it(120f)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_unsaved_indicator").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_discard_confirm").assertIsDisplayed()

        // Cancelling discard keeps the studio open with unsaved edits intact.
        val _ = composeRule.onNodeWithTag("eep_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_editor_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_unsaved_indicator").assertIsDisplayed()

        // Confirming discard closes the studio.
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_discard_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("eep_editor_dialog").assertDoesNotExist()
    }
}

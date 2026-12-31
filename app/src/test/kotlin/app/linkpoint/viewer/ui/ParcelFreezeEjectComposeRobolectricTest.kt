package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelGroupPowers
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Packet
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying parcel Freeze (`FreezeUser`, Low 168) and
 * Eject (`EjectUser`, Low 167) confirmation dialogs, `GP_LAND_ADMIN` gating, and UDP dispatch
 * across both [RadarScreen] and [WorldActionSheet].
 */
@RunWith(RobolectricTestRunner::class)
class ParcelFreezeEjectComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val circuitScope = CoroutineScope(SupervisorJob())
    private var activeCircuit: Circuit? = null
    private var receiverSocket: DatagramSocket? = null

    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val sessionId = UUID.fromString("99999999-9999-9999-9999-999999999999")
    private val otherOwnerId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val groupId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val grieferId = UUID.fromString("44444444-4444-4444-4444-444444444444")

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        receiverSocket?.close()
        receiverSocket = null
        circuitScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        parcel: ParcelInfo,
        groups: List<GroupInfo> = emptyList(),
        isEstateManager: Boolean = false,
        nearby: List<NearbyAvatar> = emptyList(),
        knownNames: Map<UUID, String> = emptyMap(),
    ): DatagramSocket {
        fun setField(name: String, value: Any?) {
            val f = ViewerSession::class.java.getDeclaredField(name)
            f.isAccessible = true
            f.set(session, value)
        }

        fun <T> setFlow(name: String, value: T) {
            val f = ViewerSession::class.java.getDeclaredField(name)
            f.isAccessible = true
            (f.get(session) as MutableStateFlow<T>).value = value
        }

        setFlow("_state", ConnectionState.CONNECTED)
        setField("agentIdBacking", selfId)
        setField("sessionIdBacking", sessionId)
        setFlow(
            "_region",
            RegionInfo(
                name = "Club Horizon",
                access = 13,
                handle = 1L,
                simOwner = otherOwnerId,
                isEstateManager = isEstateManager,
            ),
        )
        setFlow("_parcel", parcel)
        setFlow("_groups", groups)
        setFlow("_estateCovenant", null)
        setFlow("_nearby", nearby)
        setFlow("_knownNames", knownNames)

        activeCircuit?.close()
        receiverSocket?.close()
        val sock = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 3_000
        }
        receiverSocket = sock
        val circuit = Circuit(
            scope = circuitScope,
            remote = InetSocketAddress("127.0.0.1", sock.localPort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        ).apply { start() }
        activeCircuit = circuit
        setField("circuit", circuit)
        return sock
    }

    private fun receiveExpectedPacket(
        sock: DatagramSocket,
        expectedMsgId: Int,
    ): Packet {
        val buf = ByteArray(4096)
        repeat(10) {
            val dp = DatagramPacket(buf, buf.size)
            sock.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            assertNotEquals(
                "Parcel moderation must never send EstateOwnerMessage",
                Msg.EstateOwnerMessage,
                pkt.messageId,
            )
            if (pkt.messageId == expectedMsgId) {
                return pkt
            }
        }
        error("Expected packet id $expectedMsgId was not received")
    }

    private fun sampleParcel(ownerId: UUID, parcelGroupId: UUID? = null) = ParcelInfo(
        localId = 42,
        name = "Neon Club",
        description = "",
        areaSqm = 1024,
        ownerId = ownerId,
        maxPrims = 234,
        totalPrims = 20,
        musicUrl = "",
        mediaUrl = "",
        groupId = parcelGroupId,
    )

    @Test
    fun radarFreezesAndUnfreezesViaFreezeUserPacketWithoutEstateOwnerMessage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sock = configureSession(
            session = app.host.session,
            parcel = sampleParcel(ownerId = groupId, parcelGroupId = groupId),
            groups = listOf(
                GroupInfo(
                    id = groupId,
                    name = "Club Officers",
                    acceptNotices = true,
                    powers = ParcelGroupPowers.LAND_ADMIN,
                ),
            ),
            nearby = listOf(
                NearbyAvatar(id = grieferId, name = "Aria Vance", x = 128, y = 128, z = 25, distance = 12.4),
            ),
            knownNames = mapOf(grieferId to "Aria Vance"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(420.dp).height(840.dp)) {
                    RadarScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performScrollTo().performTouchInput { longClick() }
        composeRule.waitForIdle()

        val freezeChip = composeRule.onNodeWithTag("radar_action_freeze").performScrollTo()
        val _ = freezeChip.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_freeze_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_freeze_freeze_btn").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val freezePkt = receiveExpectedPacket(sock, Msg.FreezeUser)
        assertTrue((freezePkt.flags and PacketFlags.RELIABLE) != 0)
        assertEquals(0, freezePkt.flags and PacketFlags.ZEROCODE)
        val r1 = WireReader(freezePkt.body)
        assertEquals(selfId, r1.uuid())
        assertEquals(sessionId, r1.uuid())
        assertEquals(grieferId, r1.uuid())
        assertEquals(0L, r1.u32())

        // Now confirm Unfreeze (Flags = 1)
        val _ = composeRule.onNodeWithTag("radar_action_freeze").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_freeze_unfreeze_btn").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val unfreezePkt = receiveExpectedPacket(sock, Msg.FreezeUser)
        val r2 = WireReader(unfreezePkt.body)
        assertEquals(selfId, r2.uuid())
        assertEquals(sessionId, r2.uuid())
        assertEquals(grieferId, r2.uuid())
        assertEquals(1L, r2.u32())
    }

    @Test
    fun radarEjectsAndEjectsWithBanViaEjectUserPacketWithoutEstateOwnerMessage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sock = configureSession(
            session = app.host.session,
            parcel = sampleParcel(ownerId = selfId),
            nearby = listOf(
                NearbyAvatar(id = grieferId, name = "Aria Vance", x = 128, y = 128, z = 25, distance = 12.4),
            ),
            knownNames = mapOf(grieferId to "Aria Vance"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(420.dp).height(840.dp)) {
                    RadarScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performScrollTo().performTouchInput { longClick() }
        composeRule.waitForIdle()

        val ejectChip = composeRule.onNodeWithTag("radar_action_eject").performScrollTo()
        val _ = ejectChip.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_eject_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_eject_eject_only_btn").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val ejectOnlyPkt = receiveExpectedPacket(sock, Msg.EjectUser)
        assertTrue((ejectOnlyPkt.flags and PacketFlags.RELIABLE) != 0)
        assertEquals(0, ejectOnlyPkt.flags and PacketFlags.ZEROCODE)
        val r1 = WireReader(ejectOnlyPkt.body)
        assertEquals(selfId, r1.uuid())
        assertEquals(sessionId, r1.uuid())
        assertEquals(grieferId, r1.uuid())
        assertEquals(0L, r1.u32())

        // Now confirm Eject and Ban (Flags = 1)
        val _ = composeRule.onNodeWithTag("radar_action_eject").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_eject_eject_ban_btn").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val ejectBanPkt = receiveExpectedPacket(sock, Msg.EjectUser)
        val r2 = WireReader(ejectBanPkt.body)
        assertEquals(selfId, r2.uuid())
        assertEquals(sessionId, r2.uuid())
        assertEquals(grieferId, r2.uuid())
        assertEquals(1L, r2.u32())
    }

    @Test
    fun radarDisablesFreezeAndEjectForNonAdminGroupMemberWithPermissionHint() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            parcel = sampleParcel(ownerId = groupId, parcelGroupId = groupId),
            groups = listOf(
                GroupInfo(
                    id = groupId,
                    name = "Club Staff",
                    acceptNotices = true,
                    powers = ParcelGroupPowers.LAND_CHANGE_IDENTITY,
                ),
            ),
            nearby = listOf(
                NearbyAvatar(id = grieferId, name = "Aria Vance", x = 128, y = 128, z = 25, distance = 12.4),
            ),
            knownNames = mapOf(grieferId to "Aria Vance"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(420.dp).height(840.dp)) {
                    RadarScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_row_$grieferId").performScrollTo().performTouchInput { longClick() }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_action_freeze").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("radar_action_eject").performScrollTo().assertIsNotEnabled()
        val hint = app.getString(R.string.radar_moderation_no_land_permission)
        val _ = composeRule.onNodeWithText(hint).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun worldActionSheetShowsFreezeAndEjectForAuthorizedModeratorAndUpdatesStatusBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sock = configureSession(
            session = app.host.session,
            parcel = sampleParcel(ownerId = selfId),
            knownNames = mapOf(grieferId to "Aria Vance"),
        )

        val avatarObj = SimObject(
            localId = 900L,
            fullId = grieferId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
        )
        app.host.session.scene.clear()
        app.host.session.scene.putForTest(avatarObj)

        val hit = PickHit(
            obj = avatarObj,
            distance = 12.4f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = true,
            fullId = grieferId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_accordion_moderation").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_freeze").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_freeze_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_action_freeze_freeze_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val freezePkt = receiveExpectedPacket(sock, Msg.FreezeUser)
        assertNotNull(freezePkt)
        val r1 = WireReader(freezePkt.body)
        assertEquals(selfId, r1.uuid())
        assertEquals(sessionId, r1.uuid())
        assertEquals(grieferId, r1.uuid())
        assertEquals(0L, r1.u32())
        val _ = composeRule.onNodeWithTag("world_action_status").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("world_action_eject").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_eject_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_action_eject_eject_ban_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val ejectPkt = receiveExpectedPacket(sock, Msg.EjectUser)
        val r2 = WireReader(ejectPkt.body)
        assertEquals(selfId, r2.uuid())
        assertEquals(sessionId, r2.uuid())
        assertEquals(grieferId, r2.uuid())
        assertEquals(1L, r2.u32())
        val _ = composeRule.onNodeWithTag("world_action_status").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun worldActionSheetHidesFreezeAndEjectForUnauthorizedVisitor() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            parcel = sampleParcel(ownerId = otherOwnerId),
            knownNames = mapOf(grieferId to "Aria Vance"),
        )

        val avatarObj = SimObject(
            localId = 901L,
            fullId = grieferId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
        )
        app.host.session.scene.clear()
        app.host.session.scene.putForTest(avatarObj)

        val hit = PickHit(
            obj = avatarObj,
            distance = 12.4f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = true,
            fullId = grieferId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_accordion_moderation").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_mute").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("world_action_freeze").assertDoesNotExist()
        composeRule.onNodeWithTag("world_action_eject").assertDoesNotExist()
    }
}

package app.linkpoint.viewer.ui

import app.linkpoint.feature.social.R as SocialR
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupRoleUpdateType
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class GroupRoleAbilityAccordionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionConnected(
        session: ViewerSession,
        remotePort: Int = 9000,
        startCircuit: Boolean = false,
        agentId: UUID = UUID.randomUUID(),
    ) {
        val sessionId = UUID.randomUUID()
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, agentId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, sessionId)

        val loginField = ViewerSession::class.java.getDeclaredField("login")
        loginField.isAccessible = true
        loginField.set(
            session,
            LoginResult(
                agentId = agentId.toString(),
                sessionId = sessionId.toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 1234,
                simIp = "127.0.0.1",
                simPort = remotePort,
                seedCapability = "",
                firstName = "Test",
                lastName = "Resident",
                regionX = 1000,
                regionY = 1000,
                message = "Welcome",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            ),
        )

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", remotePort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        if (startCircuit) {
            activeCircuit?.start()
        }
        circuitField.set(session, activeCircuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
    }

    @Test
    fun abilityCatalogCoversAll49EditableBitsAcross14CategoriesAndExcludesBit47() {
        assertEquals(14, GROUP_ABILITY_CATEGORIES.size)
        assertEquals(49, EDITABLE_GROUP_ABILITIES.size)
        val combinedMask = EDITABLE_GROUP_ABILITIES.fold(0L) { acc, descriptor -> acc or descriptor.bit }
        assertEquals(49, java.lang.Long.bitCount(combinedMask))
        assertEquals(GroupPowers.ALL_EDITABLE_POWERS_MASK, combinedMask)
        assertFalse(EDITABLE_GROUP_ABILITIES.any { it.bit == GroupPowers.GP_MEMBER_VISIBLE_IN_DIR })

        // applyCategoryPowers preserves untouched bits (including bit 47).
        val experiences = GROUP_ABILITY_CATEGORIES.first { it.id == GroupAbilityCategoryId.EXPERIENCES }
        val baseMask = GroupPowers.GP_MEMBER_VISIBLE_IN_DIR or GroupPowers.GP_ACCOUNTING_ACCOUNTABLE
        val enabledExperiences = applyCategoryPowers(baseMask, experiences, enableAll = true)
        assertTrue(GroupPowers.hasPower(enabledExperiences, GroupPowers.GP_EXPERIENCE_ADMIN))
        assertTrue(GroupPowers.hasPower(enabledExperiences, GroupPowers.GP_EXPERIENCE_CREATOR))
        assertTrue(GroupPowers.hasPower(enabledExperiences, GroupPowers.GP_MEMBER_VISIBLE_IN_DIR))
        assertTrue(GroupPowers.hasPower(enabledExperiences, GroupPowers.GP_ACCOUNTING_ACCOUNTABLE))

        val clearedExperiences = applyCategoryPowers(enabledExperiences, experiences, enableAll = false)
        assertEquals(baseMask, clearedExperiences)
    }

    @Test
    fun roleEditorAccordionSearchFilterBulkToggleAndPreservesUntouched64BitMaskOnSave() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("70000000-0000-0000-0000-000000000001")
        val roleId = UUID.fromString("70000000-0000-0000-0000-000000000010")
        val capturedPowers = AtomicReference<Long?>()
        val capturedUpdateType = AtomicReference<Int?>()
        val packetLatch = CountDownLatch(1)

        val simSocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 2_000 }
        val receiver = Thread {
            val buf = ByteArray(4096)
            val dp = DatagramPacket(buf, buf.size)
            while (packetLatch.count > 0) {
                try {
                    simSocket.receive(dp)
                } catch (_: Exception) {
                    break
                }
                val pkt = PacketCodec.decode(buf, dp.length)
                if (pkt.messageId == Msg.GroupRoleUpdate) {
                    val r = WireReader(pkt.body)
                    r.uuid() // agentId
                    r.uuid() // sessionId
                    r.uuid() // groupId
                    r.u8() // action count
                    r.uuid() // roleId
                    r.str1() // name
                    r.str1() // description
                    r.str1() // title
                    capturedPowers.set(r.u64())
                    capturedUpdateType.set(r.u8())
                    packetLatch.countDown()
                }
            }
        }
        receiver.start()

        try {
            setSessionConnected(app.host.session, remotePort = simSocket.localPort, startCircuit = true)
            val initialPowers = GroupPowers.GP_MEMBER_VISIBLE_IN_DIR or GroupPowers.GP_LAND_DEED
            var dismissed = 0

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RoleEditorDialog(
                        host = app.host,
                        groupId = groupId,
                        existingRole = GroupRoleData(
                            roleId = roleId,
                            name = "Land Manager",
                            title = "Estate Officer",
                            description = "Manages group land.",
                            powers = initialPowers,
                            memberCount = 2,
                        ),
                        isOwnersRole = false,
                        effectivePowers = GroupPowers.ROLE_PROPERTIES or GroupPowers.ROLE_CHANGE_ACTIONS,
                        onDismiss = { dismissed++ },
                    )
                }
            }
            composeRule.waitForIdle()

            // Summary reflects 1 of 49 enabled (bit 47 is non-editable and excluded from the 49 count).
            val _ = composeRule.onNodeWithTag("group_role_abilities_count")
                .performScrollTo()
                .assertTextContains(app.resources.getQuantityString(SocialR.plurals.group_role_abilities_count, 1, 1, 49))

            // Accordion headers and Enabled only chip meet >= 48dp touch height.
            val _ = composeRule.onNodeWithTag("group_role_abilities_enabled_only_chip")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("group_role_category_header_parcel_management")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            // Expanding Parcel Management reveals its switches and bulk "Select all" button (>= 48dp).
            val _ = composeRule.onNodeWithTag("group_role_ability_bit_12")
                .performScrollTo()
                .assertIsOn()
            val _ = composeRule.onNodeWithTag("group_role_category_bulk_parcel_management")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .assertTextContains(app.getString(SocialR.string.group_role_abilities_select_all))
                .performClick()
            composeRule.waitForIdle()

            // After Select all, all 4 Parcel Management bits are enabled and bulk label flips to Clear.
            val _ = composeRule.onNodeWithTag("group_role_category_header_parcel_management")
                .performScrollTo()
                .assertTextContains("4/4")
            val _ = composeRule.onNodeWithTag("group_role_category_bulk_parcel_management")
                .performScrollTo()
                .assertTextContains(app.getString(SocialR.string.group_role_abilities_clear))

            // Search for "Experience" filters down to Experiences and auto-expands it.
            composeRule.onNodeWithTag("group_role_abilities_search_input")
                .performScrollTo()
                .performTextInput("Experience")
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("group_role_category_card_parcel_management").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("group_role_ability_bit_49")
                .performScrollTo()
                .assertIsOff()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("group_role_ability_bit_49").assertIsOn()

            // Clear search and toggle "Enabled only" -> shows only Parcel Management and Experiences.
            val _ = composeRule.onNodeWithTag("group_role_abilities_search_clear")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("group_role_abilities_enabled_only_chip")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("group_role_category_card_parcel_management")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("group_role_category_card_experiences")
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithTag("group_role_category_card_accounting").assertDoesNotExist()

            // Save role and verify the full 64-bit mask including bit 47, all 4 Parcel Management bits, and bit 49.
            val _ = composeRule.onNodeWithTag("group_role_save_button").performClick()
            composeRule.waitForIdle()

            assertEquals(1, dismissed)
            assertTrue("Expected GroupRoleUpdate UDP packet", packetLatch.await(2, TimeUnit.SECONDS))
            val expectedPowers = GroupPowers.GP_MEMBER_VISIBLE_IN_DIR or
                GroupPowers.GP_LAND_DEED or
                GroupPowers.GP_LAND_RELEASE or
                GroupPowers.GP_LAND_SET_SALE_INFO or
                GroupPowers.GP_LAND_DIVIDE_JOIN or
                GroupPowers.GP_EXPERIENCE_ADMIN
            assertEquals(expectedPowers, capturedPowers.get())
            assertEquals(GroupRoleUpdateType.UPDATE_ALL.code, capturedUpdateType.get())
        } finally {
            simSocket.close()
            receiver.join(500)
        }
    }

    @Test
    fun lockedOwnersAndReadOnlyOfficerDisableSwitchesAndHideBulkActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("71000000-0000-0000-0000-000000000001")
        val roleId = UUID.fromString("71000000-0000-0000-0000-000000000010")
        setSessionConnected(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoleEditorDialog(
                    host = app.host,
                    groupId = groupId,
                    existingRole = GroupRoleData(
                        roleId = roleId,
                        name = "Owners",
                        title = "Group Owner",
                        description = "All powers",
                        powers = GroupPowers.ALL_EDITABLE_POWERS_MASK,
                        memberCount = 1,
                    ),
                    isOwnersRole = true,
                    effectivePowers = GroupPowers.ROLE_PROPERTIES or GroupPowers.ROLE_CHANGE_ACTIONS,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(app.getString(SocialR.string.group_role_owners_locked_hint))
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_role_category_header_accounting")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("group_role_category_bulk_accounting").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_role_ability_bit_40")
            .performScrollTo()
            .assertIsOn()
            .assertIsNotEnabled()
    }

    @Test
    fun abilityChipsRenderFullCatalogCategoriesAndOverflowChipWhenCapped() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val powers = GroupPowers.GP_LAND_DEED or
            GroupPowers.GP_OBJECT_MANIPULATE or
            GroupPowers.GP_ACCOUNTING_ACCOUNTABLE or
            GroupPowers.GP_SESSION_POST_LINKS or
            GroupPowers.GP_EXPERIENCE_ADMIN or
            GroupPowers.GP_EXPERIENCE_CREATOR

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupRoleAbilityChips(
                    powers = powers,
                    maxChips = 4,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(app.getString(SocialR.string.group_ability_land_deed)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(SocialR.string.group_ability_object_manipulate)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(SocialR.string.group_ability_accounting)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(SocialR.string.group_ability_session_post_links)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_role_abilities_overflow_chip")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.resources.getQuantityString(SocialR.plurals.group_role_abilities_overflow_chip, 2, 2))
            .assertIsDisplayed()
        assertNotNull(composeRule.onNodeWithTag("group_role_abilities_overflow_chip"))
    }
}

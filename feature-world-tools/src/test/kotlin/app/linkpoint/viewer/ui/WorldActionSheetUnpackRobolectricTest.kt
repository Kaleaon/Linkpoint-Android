package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [WorldActionSheet]'s Unpack action
 * resolves and passes the linkset root prim (`worldActionRoot`) rather than a tapped child prim.
 */
@RunWith(RobolectricTestRunner::class)
class WorldActionSheetUnpackRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = liveIoTestScope()
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        app.host.session.scene.clear()
        clearRequestedObjectProps(app.host.session)
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    private fun clearRequestedObjectProps(session: ViewerSession) {
        val requestedField = ViewerSession::class.java.getDeclaredField("requestedObjectProps")
        requestedField.isAccessible = true
        val requested = requestedField.get(session)
        val clearMethod = requested.javaClass.getMethod("clear")
        val _ = clearMethod.invoke(requested)
    }

    private fun hasRequestedObjectProps(session: ViewerSession, localId: Long): Boolean {
        val requestedField = ViewerSession::class.java.getDeclaredField("requestedObjectProps")
        requestedField.isAccessible = true
        val requested = requestedField.get(session)
        val containsMethod = requested.javaClass.getMethod("contains", Any::class.java)
        return containsMethod.invoke(requested, localId) as Boolean
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        selfId: UUID,
        objectProps: Map<UUID, ObjectPropertiesInfo> = emptyMap(),
        activeGroupId: UUID? = null,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        val propsFlow = propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>
        propsFlow.value = objectProps

        val activeGroupField = ViewerSession::class.java.getDeclaredField("_activeGroupId")
        activeGroupField.isAccessible = true
        val activeGroupFlow = activeGroupField.get(session) as MutableStateFlow<UUID?>
        activeGroupFlow.value = activeGroupId

        clearRequestedObjectProps(session)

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
    fun tappingUnpackOnChildPrimPassesLinksetRootPrimAndRootName() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val rootFullId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val childFullId = UUID.fromString("33333333-3333-4333-8333-333333333333")

        val rootPrim = SimObject(
            localId = 100L,
            fullId = rootFullId,
            parentId = 0L,
            ownerId = selfId,
            position = Vec3(128f, 128f, 25f),
        )
        val childPrim = SimObject(
            localId = 101L,
            fullId = childFullId,
            parentId = rootPrim.localId,
            ownerId = selfId,
            position = Vec3(0f, 0f, 0.5f),
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(rootPrim)
        app.host.session.scene.putForTest(childPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = mapOf(
                rootFullId to ObjectPropertiesInfo(objectId = rootFullId, name = "Multi-Prim Outfit Box", ownerId = selfId),
                childFullId to ObjectPropertiesInfo(objectId = childFullId, name = "Box Lid", ownerId = selfId),
            ),
        )

        val unpackedCalls = mutableListOf<Pair<SimObject, String?>>()
        val childHit = PickHit(
            obj = childPrim,
            distance = 3.5f,
            worldPoint = Vec3(128f, 128f, 25.5f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = childFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = childHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onUnpackRezzedObject = { target, name -> unpackedCalls += target to name },
                    onDismiss = {},
                )
            }
        }

        val buildAccordion = composeRule.onNodeWithTag("world_action_accordion_build_inventory")
        val _ = buildAccordion.performScrollTo().assertIsDisplayed()
        val _ = buildAccordion.performClick()
        composeRule.waitForIdle()

        val unpackChip = composeRule.onNodeWithTag("world_action_unpack")
        val _ = unpackChip.performScrollTo().assertIsDisplayed()
        val _ = unpackChip.performClick()
        composeRule.waitForIdle()

        assertEquals(1, unpackedCalls.size)
        assertEquals("Unpack must target the linkset root prim", rootPrim.localId, unpackedCalls.single().first.localId)
        assertEquals("Unpack must pass the root prim's fullId", rootFullId, unpackedCalls.single().first.fullId)
        assertEquals("Multi-Prim Outfit Box", unpackedCalls.single().second)
    }

    @Test
    fun tappingUnpackOnStandalonePrimPassesPrimItself() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val soloFullId = UUID.fromString("44444444-4444-4444-8444-444444444444")

        val soloPrim = SimObject(
            localId = 200L,
            fullId = soloFullId,
            parentId = 0L,
            ownerId = selfId,
            position = Vec3(128f, 128f, 25f),
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(soloPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = mapOf(
                soloFullId to ObjectPropertiesInfo(objectId = soloFullId, name = "Single Prim Box", ownerId = selfId),
            ),
        )

        val unpackedCalls = mutableListOf<Pair<SimObject, String?>>()
        val soloHit = PickHit(
            obj = soloPrim,
            distance = 2.0f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = soloFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = soloHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onUnpackRezzedObject = { target, name -> unpackedCalls += target to name },
                    onDismiss = {},
                )
            }
        }

        val buildAccordion = composeRule.onNodeWithTag("world_action_accordion_build_inventory")
        val _ = buildAccordion.performScrollTo().assertIsDisplayed()
        val _ = buildAccordion.performClick()
        composeRule.waitForIdle()

        val unpackChip = composeRule.onNodeWithTag("world_action_unpack")
        val _ = unpackChip.performScrollTo().assertIsDisplayed()
        val _ = unpackChip.performClick()
        composeRule.waitForIdle()

        assertEquals(1, unpackedCalls.size)
        assertEquals(soloPrim.localId, unpackedCalls.single().first.localId)
        assertEquals("Single Prim Box", unpackedCalls.single().second)
    }

    @Test
    fun hidesUnpackChipAndUpdatesBuildInventoryCountForNonOwnedPrim() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherOwnerId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val primFullId = UUID.fromString("55555555-5555-4555-8555-555555555555")

        val otherPrim = SimObject(
            localId = 201L,
            fullId = primFullId,
            parentId = 0L,
            ownerId = otherOwnerId,
            position = Vec3(128f, 128f, 25f),
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(otherPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = mapOf(
                primFullId to ObjectPropertiesInfo(objectId = primFullId, name = "Neighbor's Vendor", ownerId = otherOwnerId),
            ),
        )

        val hit = PickHit(
            obj = otherPrim,
            distance = 2.0f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = primFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        // 3 base (Edit, Build, Contents) + 0 attach + 0 unpack + 2 world inventory (Take, Take Copy) = 5
        val buildAccordion = composeRule.onNodeWithTag("world_action_accordion_build_inventory")
        val _ = buildAccordion.performScrollTo().assertIsDisplayed().assertTextContains("5")
        val _ = buildAccordion.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_action_unpack").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_action_take").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_action_take_copy").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun showsUnpackChipForGroupOwnedModifiablePrimWithMatchingActiveGroupAndHidesWhenMismatched() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val groupId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val primFullId = UUID.fromString("77777777-7777-4777-8777-777777777777")

        val groupPrim = SimObject(
            localId = 202L,
            fullId = primFullId,
            parentId = 0L,
            ownerId = null,
            position = Vec3(128f, 128f, 25f),
        )
        val groupProps = ObjectPropertiesInfo(
            objectId = primFullId,
            name = "Group Supply Crate",
            ownerId = null,
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(groupPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = mapOf(primFullId to groupProps),
            activeGroupId = groupId,
        )

        val hit = PickHit(
            obj = groupPrim,
            distance = 2.0f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = primFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val buildAccordion = composeRule.onNodeWithTag("world_action_accordion_build_inventory")
        val _ = buildAccordion.performScrollTo().assertIsDisplayed()
        val _ = buildAccordion.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_unpack").performScrollTo().assertIsDisplayed()

        // Switch active group away -> Unpack chip hides immediately.
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = mapOf(primFullId to groupProps),
            activeGroupId = UUID.fromString("88888888-8888-4888-8888-888888888888"),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_action_unpack").assertDoesNotExist()
    }

    @Test
    fun keepsUnpackChipVisibleWhenOwnerMetadataIsNotYetLoaded() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val primFullId = UUID.fromString("88888888-8888-4888-8888-888888888888")

        val unknownOwnerPrim = SimObject(
            localId = 203L,
            fullId = primFullId,
            parentId = 0L,
            ownerId = null,
            position = Vec3(128f, 128f, 25f),
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(unknownOwnerPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = emptyMap(),
        )

        val hit = PickHit(
            obj = unknownOwnerPrim,
            distance = 2.0f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = primFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val buildAccordion = composeRule.onNodeWithTag("world_action_accordion_build_inventory")
        val _ = buildAccordion.performScrollTo().assertIsDisplayed()
        val _ = buildAccordion.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_unpack").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun childPrimOnForSaleRootFetchesBothPropsShowsBuyChipOpensBuySheetAndUnpacksRoot() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val rootFullId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val childFullId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")

        val rootPrim = SimObject(
            localId = 300L,
            fullId = rootFullId,
            parentId = 0L,
            ownerId = selfId,
            position = Vec3(128f, 128f, 25f),
        )
        val childPrim = SimObject(
            localId = 301L,
            fullId = childFullId,
            parentId = rootPrim.localId,
            ownerId = selfId,
            position = Vec3(0f, 0f, 0.5f),
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(rootPrim)
        app.host.session.scene.putForTest(childPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = mapOf(
                rootFullId to ObjectPropertiesInfo(
                    objectId = rootFullId,
                    name = "Multi-Prim Vendor Root",
                    ownerId = selfId,
                    saleType = 2,
                    salePrice = 250,
                ),
                childFullId to ObjectPropertiesInfo(
                    objectId = childFullId,
                    name = "Vendor Display Panel",
                    ownerId = selfId,
                    saleType = 0,
                    salePrice = 0,
                ),
            ),
        )

        val unpackedCalls = mutableListOf<Pair<SimObject, String?>>()
        val childHit = PickHit(
            obj = childPrim,
            distance = 3.0f,
            worldPoint = Vec3(128f, 128f, 25.5f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = childFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = childHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onUnpackRezzedObject = { target, name -> unpackedCalls += target to name },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "WorldActionSheet must request ObjectProperties for the tapped child prim",
            hasRequestedObjectProps(app.host.session, childPrim.localId),
        )
        assertTrue(
            "WorldActionSheet must request ObjectProperties for the linkset root prim",
            hasRequestedObjectProps(app.host.session, rootPrim.localId),
        )

        val buyChip = composeRule.onNodeWithTag("world_action_buy")
        val _ = buyChip.performScrollTo().assertIsDisplayed().assertTextContains("250", substring = true)
        val _ = buyChip.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("object_buy_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Multi-Prim Vendor Root", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_buy_amount").assertTextContains("250", substring = true)

        // Dismiss the buy sheet and verify Unpack uses root metadata
        val _ = composeRule.onNodeWithTag("object_buy_cancel").performScrollTo().performClick()
        composeRule.waitForIdle()

        val buildAccordion = composeRule.onNodeWithTag("world_action_accordion_build_inventory")
        val _ = buildAccordion.performScrollTo().assertIsDisplayed()
        val _ = buildAccordion.performClick()
        composeRule.waitForIdle()

        val unpackChip = composeRule.onNodeWithTag("world_action_unpack")
        val _ = unpackChip.performScrollTo().assertIsDisplayed()
        val _ = unpackChip.performClick()
        composeRule.waitForIdle()

        assertEquals(1, unpackedCalls.size)
        assertEquals(rootPrim.localId, unpackedCalls.single().first.localId)
        assertEquals("Multi-Prim Vendor Root", unpackedCalls.single().second)
    }

    @Test
    fun objectDetailsDialogOnChildPrimFetchesBothPropsAndGatesBuyOnRoot() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val ownerId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val rootFullId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val childFullId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")

        val rootPrim = SimObject(
            localId = 310L,
            fullId = rootFullId,
            parentId = 0L,
            ownerId = ownerId,
            position = Vec3(128f, 128f, 25f),
        )
        val childPrim = SimObject(
            localId = 311L,
            fullId = childFullId,
            parentId = rootPrim.localId,
            ownerId = ownerId,
            position = Vec3(0f, 0f, 0.5f),
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(rootPrim)
        app.host.session.scene.putForTest(childPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = mapOf(
                rootFullId to ObjectPropertiesInfo(
                    objectId = rootFullId,
                    name = "Details Vendor Root",
                    ownerId = ownerId,
                    saleType = 2,
                    salePrice = 475,
                ),
                childFullId to ObjectPropertiesInfo(
                    objectId = childFullId,
                    name = "Details Vendor Child",
                    ownerId = ownerId,
                    saleType = 0,
                    salePrice = 0,
                ),
            ),
        )

        val childHit = PickHit(
            obj = childPrim,
            distance = 3.0f,
            worldPoint = Vec3(128f, 128f, 25.5f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = childFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectDetailsDialog(
                    host = app.host,
                    hit = childHit,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "ObjectDetailsDialog must request ObjectProperties for the tapped child prim",
            hasRequestedObjectProps(app.host.session, childPrim.localId),
        )
        assertTrue(
            "ObjectDetailsDialog must request ObjectProperties for the linkset root prim",
            hasRequestedObjectProps(app.host.session, rootPrim.localId),
        )

        val buyButton = composeRule.onNodeWithTag("object_dialog_buy")
        val _ = buyButton.performScrollTo().assertIsDisplayed().assertTextContains("475", substring = true)
        val _ = buyButton.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("object_buy_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Details Vendor Root", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_buy_amount").assertTextContains("475", substring = true)
    }

    @Test
    fun childIndividuallyForSaleFallsBackToChildPropsWhenRootIsNotForSale() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val ownerId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val rootFullId = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee")
        val childFullId = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")

        val rootPrim = SimObject(
            localId = 320L,
            fullId = rootFullId,
            parentId = 0L,
            ownerId = ownerId,
            position = Vec3(128f, 128f, 25f),
        )
        val childPrim = SimObject(
            localId = 321L,
            fullId = childFullId,
            parentId = rootPrim.localId,
            ownerId = ownerId,
            position = Vec3(0f, 0f, 0.5f),
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(rootPrim)
        app.host.session.scene.putForTest(childPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = mapOf(
                rootFullId to ObjectPropertiesInfo(
                    objectId = rootFullId,
                    name = "Display Shelf",
                    ownerId = ownerId,
                    saleType = 0,
                    salePrice = 0,
                ),
                childFullId to ObjectPropertiesInfo(
                    objectId = childFullId,
                    name = "Collectible Figurine",
                    ownerId = ownerId,
                    saleType = 1,
                    salePrice = 125,
                ),
            ),
        )

        val childHit = PickHit(
            obj = childPrim,
            distance = 2.5f,
            worldPoint = Vec3(128f, 128f, 25.5f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = childFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = childHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val buyChip = composeRule.onNodeWithTag("world_action_buy")
        val _ = buyChip.performScrollTo().assertIsDisplayed().assertTextContains("125", substring = true)
        val _ = buyChip.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("object_buy_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_buy_amount").assertTextContains("125", substring = true)
    }

    @Test
    fun childPrimWithRootMissingFullIdStillRequestsRootPropsWithoutCrashing() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val childFullId = UUID.fromString("12121212-1212-4212-8212-121212121212")

        val rootPrimWithoutFullId = SimObject(
            localId = 330L,
            fullId = null,
            parentId = 0L,
            ownerId = selfId,
            position = Vec3(128f, 128f, 25f),
        )
        val childPrim = SimObject(
            localId = 331L,
            fullId = childFullId,
            parentId = rootPrimWithoutFullId.localId,
            ownerId = selfId,
            position = Vec3(0f, 0f, 0.5f),
        )

        app.host.session.scene.clear()
        app.host.session.scene.putForTest(rootPrimWithoutFullId)
        app.host.session.scene.putForTest(childPrim)
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            objectProps = emptyMap(),
        )

        val childHit = PickHit(
            obj = childPrim,
            distance = 2.5f,
            worldPoint = Vec3(128f, 128f, 25.5f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = childFullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = childHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "WorldActionSheet must request ObjectProperties for the tapped child prim",
            hasRequestedObjectProps(app.host.session, childPrim.localId),
        )
        assertTrue(
            "WorldActionSheet must request ObjectProperties for the linkset root even when fullId is null",
            hasRequestedObjectProps(app.host.session, rootPrimWithoutFullId.localId),
        )
    }
}

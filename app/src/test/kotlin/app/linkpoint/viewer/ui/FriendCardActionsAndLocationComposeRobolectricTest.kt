package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class FriendCardActionsAndLocationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun resolveFriendOnlineLocationHandlesSameRegionRemoteAndRestrictedFriends() {
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val sameRegionNoMapId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val remoteWithMapId = UUID.fromString("00000000-0000-0000-0000-000000000003")
        val remoteNoMapId = UUID.fromString("00000000-0000-0000-0000-000000000004")
        val offlineId = UUID.fromString("00000000-0000-0000-0000-000000000005")

        val region = RegionInfo(name = "Da Boom", access = 13, handle = 1L)
        val nearbyById = mapOf(
            sameRegionNoMapId to NearbyAvatar(
                id = sameRegionNoMapId,
                name = "Nyx Vaher",
                x = 128,
                y = 128,
                z = 26,
                distance = 4.0,
            ),
        )
        val remoteLoc = TrackedFriendLocation.fromFindAgentReply(
            friendId = remoteWithMapId,
            friendName = "Kit Sandalwood",
            globalX = 1002.0 * 256.0 + 112.0,
            globalY = 1003.0 * 256.0 + 44.0,
        )
        val mapBlocks = mapOf(
            (1002 to 1003) to MapBlockInfo(
                x = 1002,
                y = 1003,
                name = "Bay City - Hollywood",
                access = 13,
                regionFlags = 0L,
                waterHeight = 20,
                agents = 5,
                mapImageId = UUID(0L, 0L),
            ),
        )

        val sameRegionFriend = Friend(
            id = sameRegionNoMapId,
            name = "Nyx Vaher",
            online = true,
            rightsGiven = FriendRights.ONLINE,
            rightsHas = FriendRights.ONLINE,
        )
        val sameLoc = resolveFriendOnlineLocation(
            friend = sameRegionFriend,
            selfId = selfId,
            nearbyById = nearbyById,
            region = region,
            friendLocations = emptyMap(),
            mapBlocks = mapBlocks,
        )
        assertNotNull(sameLoc)
        assertEquals("Da Boom <128, 128, 26>", sameLoc!!.formattedText)
        assertFalse(sameLoc.canLocateOnMap)

        val remoteFriend = Friend(
            id = remoteWithMapId,
            name = "Kit Sandalwood",
            online = true,
            rightsGiven = FriendRights.ONLINE or FriendRights.MAP,
            rightsHas = FriendRights.ONLINE or FriendRights.MAP,
        )
        val resolvedRemote = resolveFriendOnlineLocation(
            friend = remoteFriend,
            selfId = selfId,
            nearbyById = nearbyById,
            region = region,
            friendLocations = mapOf(remoteWithMapId to remoteLoc),
            mapBlocks = mapBlocks,
        )
        assertNotNull(resolvedRemote)
        assertEquals("Bay City - Hollywood <112, 44>", resolvedRemote!!.formattedText)
        assertTrue(resolvedRemote.canLocateOnMap)

        // Unresolved mapBlocks omits cross-region row instead of fabricating a region name
        assertNull(
            resolveFriendOnlineLocation(
                friend = remoteFriend,
                selfId = selfId,
                nearbyById = emptyMap(),
                region = region,
                friendLocations = mapOf(remoteWithMapId to remoteLoc),
                mapBlocks = emptyMap(),
            ),
        )

        // Remote friend without MAP rights omits location
        val restrictedFriend = Friend(
            id = remoteNoMapId,
            name = "Private Resident",
            online = true,
            rightsGiven = FriendRights.ONLINE,
            rightsHas = FriendRights.ONLINE,
        )
        assertNull(
            resolveFriendOnlineLocation(
                friend = restrictedFriend,
                selfId = selfId,
                nearbyById = emptyMap(),
                region = region,
                friendLocations = mapOf(remoteNoMapId to remoteLoc.copy(friendId = remoteNoMapId)),
                mapBlocks = mapBlocks,
            ),
        )

        // Offline friend omits location even if present in nearby/cache
        val offlineFriend = sameRegionFriend.copy(id = offlineId, online = false)
        assertNull(
            resolveFriendOnlineLocation(
                friend = offlineFriend,
                selfId = selfId,
                nearbyById = mapOf(offlineId to nearbyById.getValue(sameRegionNoMapId).copy(id = offlineId)),
                region = region,
                friendLocations = mapOf(offlineId to remoteLoc.copy(friendId = offlineId)),
                mapBlocks = mapBlocks,
            ),
        )
    }

    @Test
    fun friendCardSeparatesPermissionsFromFourButtonFooterDispatchesCallbacksAndShowsLocations() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nyxId = UUID.fromString("11111111-2222-3333-4444-555555555551")
        val kitId = UUID.fromString("11111111-2222-3333-4444-555555555552")
        val sableId = UUID.fromString("11111111-2222-3333-4444-555555555553")

        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = nyxId,
                    name = "Nyx Vaher",
                    online = true,
                    rightsGiven = FriendRights.ONLINE or FriendRights.MAP or FriendRights.MODIFY,
                    rightsHas = FriendRights.ONLINE,
                ),
                Friend(
                    id = kitId,
                    name = "Kit Sandalwood",
                    online = true,
                    rightsGiven = FriendRights.ONLINE or FriendRights.MAP,
                    rightsHas = FriendRights.ONLINE or FriendRights.MAP,
                ),
                Friend(
                    id = sableId,
                    name = "Sable Ashgrove",
                    online = false,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_region",
            RegionInfo(name = "Da Boom", access = 13, handle = 1L),
        )
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(NearbyAvatar(id = nyxId, name = "Nyx Vaher", x = 128, y = 128, z = 26, distance = 5.0)),
        )
        setSessionFlow(
            app.host.session,
            "_friendLocations",
            mapOf(
                kitId to TrackedFriendLocation.fromFindAgentReply(
                    friendId = kitId,
                    friendName = "Kit Sandalwood",
                    globalX = 1002.0 * 256.0 + 112.0,
                    globalY = 1003.0 * 256.0 + 44.0,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_mapBlocks",
            mapOf(
                (1002 to 1003) to MapBlockInfo(
                    x = 1002,
                    y = 1003,
                    name = "Bay City - Hollywood",
                    access = 13,
                    regionFlags = 0L,
                    waterHeight = 20,
                    agents = 3,
                    mapImageId = UUID(0L, 0L),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        // Same-region online friend shows <RegionName> <x, y, z>, primary IM visible, permissions/secondary actions collapsed
        val _ = composeRule.onNodeWithTag("friends_list").performScrollToNode(hasTestTag("friend_row_disclosure_toggle_$nyxId"))
        val _ = composeRule.onNodeWithTag("friend_row_location_$nyxId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Da Boom <128, 128, 26>", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("friend_row_im_$nyxId").assertIsDisplayed()
        composeRule.onNodeWithTag("friend_row_permissions_$nyxId").assertDoesNotExist()
        composeRule.onNodeWithTag("friend_row_actions_$nyxId").assertDoesNotExist()
        val nyxToggle = composeRule.onNodeWithTag("friend_row_disclosure_toggle_$nyxId")
        assertTrue(
            "Friend disclosure toggle height must be >= 48.dp",
            nyxToggle.getUnclippedBoundsInRoot().height >= 48.dp,
        )
        val _ = nyxToggle.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friends_list").performScrollToNode(hasTestTag("friend_row_pay_$nyxId"))

        // Permission strip is above divider, and divider is above the 4-button action footer
        val permBounds = composeRule.onNodeWithTag("friend_row_permissions_$nyxId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onNodeWithTag("friend_row_divider_$nyxId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val actionsBounds = composeRule.onNodeWithTag("friend_row_actions_$nyxId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Permission strip must sit above divider", permBounds.bottom <= dividerBounds.top + 1.dp)
        assertTrue("Divider must sit above action footer", dividerBounds.bottom <= actionsBounds.top + 1.dp)

        // All permission and action chips maintain >= 48.dp touch target height and entity-scoped labels
        for (tag in listOf(
            "friend_row_perm_online_$nyxId",
            "friend_row_perm_map_$nyxId",
            "friend_row_perm_modify_$nyxId",
            "friend_row_im_$nyxId",
            "friend_row_offer_tp_$nyxId",
            "friend_row_profile_$nyxId",
            "friend_row_pay_$nyxId",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            val height = node.getUnclippedBoundsInRoot().height
            assertTrue("Chip $tag height $height must be >= 48.dp", height >= 48.dp)
            val descriptions = node.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
            assertTrue(
                "Chip $tag must include friend name in accessibility label: $descriptions",
                descriptions.any { it.contains("Nyx Vaher") },
            )
        }

        // Tapping Profile opens host.profileTarget
        val _ = composeRule.onNodeWithTag("friend_row_profile_$nyxId").performClick()
        composeRule.waitForIdle()
        assertEquals(nyxId to "Nyx Vaher", app.host.profileTarget.value)

        // Tapping Pay L$ opens host.paymentTarget
        val _ = composeRule.onNodeWithTag("friend_row_pay_$nyxId").performClick()
        composeRule.waitForIdle()
        assertEquals(PaymentTarget.Resident(nyxId, "Nyx Vaher"), app.host.paymentTarget.value)

        // Tapping Message opens host.imTarget
        val _ = composeRule.onNodeWithTag("friend_row_im_$nyxId").performClick()
        composeRule.waitForIdle()
        assertEquals(nyxId to "Nyx Vaher", app.host.imTarget.value)

        // Remote map-permitted friend displays <RegionName> <x, y> and tapping locates on map
        val _ = composeRule.onNodeWithTag("friends_list").performScrollToNode(hasTestTag("friend_row_$kitId"))
        val kitLocNode = composeRule.onNodeWithTag("friend_row_location_$kitId")
        val _ = kitLocNode.assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Bay City - Hollywood <112, 44>").assertIsDisplayed()
        assertTrue(
            "Clickable location row must maintain >= 48.dp height",
            kitLocNode.getUnclippedBoundsInRoot().height >= 48.dp,
        )
        val _ = kitLocNode.performClick()
        composeRule.waitForIdle()
        assertEquals("MAP", app.host.pendingTabNavigation.value?.second)

        // Offline friend omits location row, keeps Profile & Pay L$ enabled, disables Offer TP when disconnected
        val _ = composeRule.onNodeWithTag("friends_list").performScrollToNode(hasTestTag("friend_row_$sableId"))
        composeRule.onNodeWithTag("friend_row_location_$sableId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("friends_list").performScrollToNode(hasTestTag("friend_row_disclosure_toggle_$sableId"))
        val _ = composeRule.onNodeWithTag("friend_row_disclosure_toggle_$sableId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friends_list").performScrollToNode(hasTestTag("friend_row_pay_$sableId"))
        val _ = composeRule.onNodeWithTag("friend_row_profile_$sableId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("friend_row_pay_$sableId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("friend_row_offer_tp_$sableId").assertIsNotEnabled()

        // Conference select mode hides permission strip, divider, and action footer
        val _ = composeRule.onNodeWithTag("friends_list").performScrollToNode(hasTestTag("friends_conference_select_toggle"))
        val _ = composeRule.onNodeWithTag("friends_conference_select_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("friend_row_permissions_$nyxId").assertDoesNotExist()
        composeRule.onNodeWithTag("friend_row_divider_$nyxId").assertDoesNotExist()
        composeRule.onNodeWithTag("friend_row_actions_$nyxId").assertDoesNotExist()
    }

    @Test
    fun friendOnlineLocationRowUsesTileShapeAndHorizontalPaddingUnderM3Expressive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val kitId = UUID.fromString("22222222-3333-4444-5555-666666666661")
        val longRegionName = "Bay City - North Harbor Promenade and Waterfront Plaza"

        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = kitId,
                    name = "Kit Sandalwood",
                    online = true,
                    rightsGiven = FriendRights.ONLINE or FriendRights.MAP,
                    rightsHas = FriendRights.ONLINE or FriendRights.MAP,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_region",
            RegionInfo(name = "Da Boom", access = 13, handle = 1L),
        )
        setSessionFlow(app.host.session, "_nearby", emptyList<NearbyAvatar>())
        setSessionFlow(
            app.host.session,
            "_friendLocations",
            mapOf(
                kitId to TrackedFriendLocation.fromFindAgentReply(
                    friendId = kitId,
                    friendName = "Kit Sandalwood",
                    globalX = 1002.0 * 256.0 + 112.0,
                    globalY = 1003.0 * 256.0 + 44.0,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_mapBlocks",
            mapOf(
                (1002 to 1003) to MapBlockInfo(
                    x = 1002,
                    y = 1003,
                    name = longRegionName,
                    access = 13,
                    regionFlags = 0L,
                    waterHeight = 20,
                    agents = 3,
                    mapImageId = UUID(0L, 0L),
                ),
            ),
        )

        var expectedTileShape: Shape? = null
        var pillChipShape: Shape? = null
        var expectedHorizontalInset: Dp? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                val look = LocalLinkpointLook.current
                expectedTileShape = look.tileShape
                pillChipShape = look.chipShape
                expectedHorizontalInset = look.densityTokens.compactSpacing
                Box(Modifier.width(360.dp).height(800.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val tileShape = requireNotNull(expectedTileShape)
        val chipShape = requireNotNull(pillChipShape)
        val horizontalInset = requireNotNull(expectedHorizontalInset)
        assertEquals(RoundedCornerShape(999.dp), chipShape)
        assertNotEquals(chipShape, tileShape)

        val _ = composeRule.onNodeWithTag("friends_list").performScrollToNode(hasTestTag("friend_row_location_$kitId"))
        val locInteraction = composeRule.onNodeWithTag("friend_row_location_$kitId")
        val _ = locInteraction.assertIsDisplayed()
        val locBounds = locInteraction.getUnclippedBoundsInRoot()
        assertTrue(
            "Clickable location row under M3_EXPRESSIVE must maintain >= 48.dp height, got ${locBounds.height}",
            locBounds.height >= 48.dp,
        )

        val locSemantics = locInteraction.fetchSemanticsNode()
        assertEquals(Role.Button, locSemantics.config[SemanticsProperties.Role])

        val appliedShapes = collectNodeShapes(locSemantics.layoutInfo)
        assertTrue(
            "friend_row_location_$kitId must use tileShape ($tileShape), found $appliedShapes",
            appliedShapes.contains(tileShape),
        )
        assertFalse(
            "friend_row_location_$kitId must not use pill chipShape ($chipShape), found $appliedShapes",
            appliedShapes.contains(chipShape),
        )

        val textBounds = composeRule
            .onNodeWithText("$longRegionName <112, 44>", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Location row text must stay inset from right edge by at least $horizontalInset (rowRight=${locBounds.right}, textRight=${textBounds.right})",
            locBounds.right - textBounds.right >= horizontalInset - 0.5.dp,
        )
        assertTrue(
            "Location row content must be inset from left edge past icon + horizontal padding (rowLeft=${locBounds.left}, textLeft=${textBounds.left})",
            textBounds.left - locBounds.left >= horizontalInset + 16.dp - 0.5.dp,
        )

        val _ = locInteraction.performClick()
        composeRule.waitForIdle()
        assertEquals("MAP", app.host.pendingTabNavigation.value?.second)
    }

    private fun collectNodeShapes(layoutInfo: LayoutInfo): List<Shape> = buildList {
        layoutInfo.getModifierInfo().forEach { info ->
            val mod = info.modifier
            var clazz: Class<*>? = mod.javaClass
            while (clazz != null && clazz != Any::class.java) {
                clazz.declaredFields
                    .filter { field -> field.name == "shape" && Shape::class.java.isAssignableFrom(field.type) }
                    .forEach { field ->
                        field.isAccessible = true
                        (field.get(mod) as? Shape)?.let(::add)
                    }
                clazz = clazz.superclass
            }
        }
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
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
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
class RadarPolarScopeAndInlineActionsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun setAutoPilotState(session: ViewerSession, value: AutoPilotState) {
        val stateField = ViewerSession::class.java.getDeclaredField("teleportState")
        stateField.isAccessible = true
        val teleportState = stateField.get(session)
        val flowField = teleportState.javaClass.getDeclaredField("_autoPilot")
        flowField.isAccessible = true
        val flow = flowField.get(teleportState) as MutableStateFlow<AutoPilotState>
        flow.value = value
    }

    @Test
    fun sqrtPolarProjectionSeparatesWhisperChatAndShoutRingsAndCentersCornerResident() {
        val w = 300f
        val h = 300f
        val cx = w / 2f
        val cy = h / 2f

        val whisperRing = RadarAccessibility.polarRingRadiusPx(RadarAccessibility.WHISPER_RANGE_METERS, w, h)
        val chatRing = RadarAccessibility.polarRingRadiusPx(RadarAccessibility.SAY_RANGE_METERS, w, h)
        val shoutRing = RadarAccessibility.polarRingRadiusPx(RadarAccessibility.SHOUT_RANGE_METERS, w, h)
        assertTrue(whisperRing > 0f)
        assertTrue(whisperRing < chatRing)
        assertTrue(chatRing < shoutRing)

        // Resident standing at region corner (2, 2) stays centered with zero clipping.
        val selfX = 2f
        val selfY = 2f
        val selfOffset = RadarAccessibility.polarCoordsToCanvasOffset(selfX, selfY, selfX, selfY, w, h)
        assertEquals(cx, selfOffset.x, 0.01f)
        assertEquals(cy, selfOffset.y, 0.01f)

        // Targets at 5m, 15m, and 80m east fall strictly inside Whisper, Chat, and Shout bands.
        val p5 = RadarAccessibility.polarCoordsToCanvasOffset(selfX + 5f, selfY, selfX, selfY, w, h)
        val p15 = RadarAccessibility.polarCoordsToCanvasOffset(selfX + 15f, selfY, selfX, selfY, w, h)
        val p80 = RadarAccessibility.polarCoordsToCanvasOffset(selfX + 80f, selfY, selfX, selfY, w, h)
        val r5 = hypot(p5.x - cx, p5.y - cy)
        val r15 = hypot(p15.x - cx, p15.y - cy)
        val r80 = hypot(p80.x - cx, p80.y - cy)

        assertTrue("5m target should lie inside Whisper 10m ring", r5 > 0f && r5 < whisperRing)
        assertTrue("15m target should lie between Whisper 10m and Chat 20m rings", r15 > whisperRing && r15 < chatRing)
        assertTrue("80m target should lie between Chat 20m and Shout 100m rings", r80 > chatRing && r80 < shoutRing)
        assertTrue("Corner-relative blips must stay within canvas bounds", p80.x in 0f..w && p80.y in 0f..h)

        // Beyond 100m clamps to outer perimeter
        val p220 = RadarAccessibility.polarCoordsToCanvasOffset(selfX + 220f, selfY, selfX, selfY, w, h)
        val r220 = hypot(p220.x - cx, p220.y - cy)
        assertEquals(shoutRing, r220, 0.05f)
    }

    @Test
    fun distanceBandClassificationCoversAllFourBands() {
        assertEquals(RadarDistanceBand.WHISPER, RadarAccessibility.classifyDistanceBand(0f))
        assertEquals(RadarDistanceBand.WHISPER, RadarAccessibility.classifyDistanceBand(10f))
        assertEquals(RadarDistanceBand.CHAT, RadarAccessibility.classifyDistanceBand(10.1f))
        assertEquals(RadarDistanceBand.CHAT, RadarAccessibility.classifyDistanceBand(20f))
        assertEquals(RadarDistanceBand.SHOUT, RadarAccessibility.classifyDistanceBand(20.1f))
        assertEquals(RadarDistanceBand.SHOUT, RadarAccessibility.classifyDistanceBand(100f))
        assertEquals(RadarDistanceBand.OUT_OF_RANGE, RadarAccessibility.classifyDistanceBand(100.5f))
        assertEquals(RadarDistanceBand.OUT_OF_RANGE, RadarAccessibility.classifyDistanceBand(Float.POSITIVE_INFINITY))
    }

    @Test
    fun objectModePolarHitTestingAndSemanticsSelectObjectsWithoutAvatarFallback() {
        val w = 300f
        val h = 300f
        val selfX = 128f
        val selfY = 128f
        val nearObj = AreaSearchItem(
            localId = 101L,
            fullId = UUID(0L, 101L),
            name = "Crystal Obelisk",
            hoverText = null,
            ownerName = "Builder",
            isAvatar = false,
            isAttachment = false,
            isScripted = true,
            isLight = false,
            worldPos = Vec3(128f, 143f, 26f),
            distanceMeters = 15f,
        )
        val farObj = nearObj.copy(
            localId = 202L,
            fullId = UUID(0L, 202L),
            name = "Far Archway",
            worldPos = Vec3(198f, 128f, 26f),
            distanceMeters = 70f,
        )

        val expectedOffset = RadarAccessibility.polarCoordsToCanvasOffset(
            nearObj.worldPos.x,
            nearObj.worldPos.y,
            selfX,
            selfY,
            w,
            h,
        )
        val hit = RadarAccessibility.hitTestObjectOnCanvas(
            tapX = expectedOffset.x + 1f,
            tapY = expectedOffset.y - 1f,
            selfX = selfX,
            selfY = selfY,
            canvasWidth = w,
            canvasHeight = h,
            nearbyObjects = listOf(nearObj, farObj),
            hitRadiusPx = 22f,
        )
        assertNotNull(hit)
        assertEquals(101L, hit?.localId)

        val miss = RadarAccessibility.hitTestObjectOnCanvas(
            tapX = w / 2f,
            tapY = h / 2f,
            selfX = selfX,
            selfY = selfY,
            canvasWidth = w,
            canvasHeight = h,
            nearbyObjects = listOf(nearObj, farObj),
            hitRadiusPx = 20f,
        )
        assertNull(miss)

        val summary = RadarAccessibility.summarizeRadarObjects(
            nearbyObjects = listOf(nearObj, farObj),
            selfPosition = floatArrayOf(selfX, selfY, 25f),
        )
        assertTrue(summary is UiText.StringResource)
        val summaryRes = summary as UiText.StringResource
        assertEquals(
            UiText.PluralResource(app.linkpoint.viewer.R.plurals.social_radar_objects_nearby, 2, 2),
            summaryRes.args.firstOrNull(),
        )

        var selectedObjectId: Long? = null
        val sem = RadarAccessibility.buildRadarCanvasSemantics(
            summary = "Object radar: 2 objects nearby",
            nearestAvatar = null,
            tapToTeleportMode = true,
            hideNames = false,
            onSelectNearest = null,
            onActivateCenter = { error("Object mode must not expose region center teleport/walk action") },
            isObjectMode = true,
            nearestObject = nearObj,
            onSelectNearestObject = { selectedObjectId = it.localId },
        )
        val config = androidx.compose.ui.semantics.SemanticsConfiguration().apply(sem)
        val actions = config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
        assertEquals(1, actions.size)
        assertTrue(actions.first().label.contains("Crystal Obelisk"))
        assertFalse(actions.any { it.label.contains("Teleport", ignoreCase = true) })
        assertTrue(actions.first().action())
        assertEquals(101L, selectedObjectId)
    }

    @Test
    fun avatarRowTapExpandsEverydayActionsAndModerationToggleRevealsGatedModerationBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetId = UUID(0L, 4242L)
        val farId = UUID(0L, 4243L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(targetId, "Maya Vance", x = 132, y = 132, z = 28, distance = 6.0),
                NearbyAvatar(farId, "Alex Resident", x = 160, y = 128, z = 25, distance = 32.0),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(420.dp).height(840.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_ring_legend").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertIsDisplayed()

        // Before tapping, neither everyday inline actions nor moderation bar are expanded.
        composeRule.onNodeWithTag("radar_selected_action_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("radar_moderation_bar_$targetId").assertDoesNotExist()

        // Tapping the avatar row expands everyday actions only.
        val _ = composeRule.onNodeWithTag("radar_row_$targetId").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_selected_action_bar").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_action_profile").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_action_im").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_action_track").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_action_teleport").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_action_offer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("radar_moderation_bar_$targetId").assertDoesNotExist()

        // Activating the More chip opens the modal overflow sheet containing moderation actions.
        val _ = composeRule.onNodeWithTag("radar_action_more_$targetId").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_avatar_overflow_sheet_$targetId").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_moderation_bar_$targetId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_avatar_overflow_moderation_toggle_$targetId")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_moderation_bar_$targetId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_action_block").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_action_derender").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_action_report_abuse").assertIsDisplayed()

        // Land moderation actions are gated disabled when disconnected / lacking parcel permissions.
        val _ = composeRule.onNodeWithTag("radar_action_freeze").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("radar_action_eject").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("radar_action_ban").assertIsNotEnabled()
    }

    @Test
    fun objectModeRowExpandsObjectActionsAndModerationBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objLocalId = 777L
        val objFullId = UUID(0L, 777L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        app.host.session.scene.putForTest(
            SimObject(
                localId = objLocalId,
                fullId = objFullId,
                pcode = PCode.PRIM,
                position = Vec3(136f, 128f, 27f),
                text = "Hover Beacon",
            ),
        )

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "object")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(420.dp).height(840.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("radar_object_row_$objLocalId").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        // Tap object row to expand capped 4 primary object actions + More.
        val _ = composeRule.onNodeWithTag("radar_object_row_$objLocalId").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_object_inspect_$objLocalId").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_object_touch_$objLocalId").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_object_track_$objLocalId").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_object_focus_$objLocalId").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("radar_object_derender_$objLocalId").assertDoesNotExist()
        composeRule.onNodeWithTag("radar_object_moderation_bar_$objLocalId").assertDoesNotExist()

        // Tapping More opens the object overflow sheet with Derender and moderation actions.
        val _ = composeRule.onNodeWithTag("radar_object_action_more_$objLocalId").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_object_overflow_sheet_$objLocalId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_object_derender_$objLocalId").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_object_moderation_bar_$objLocalId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_object_overflow_moderation_toggle_$objLocalId")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_object_moderation_bar_$objLocalId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_object_return_$objLocalId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_object_mute_owner_$objLocalId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_object_block_$objLocalId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_object_report_$objLocalId").assertIsDisplayed()
    }

    @Test
    fun avatarSearchFilterChipsEmptyStateAndPolarScopeUnfilteredWorkEndToEnd() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nearFriendId = UUID(0L, 5001L)
        val farFriendId = UUID(0L, 5002L)
        val skyStrangerId = UUID(0L, 5003L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(id = nearFriendId, name = "Maya Vance", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = farFriendId, name = "Liam Brooks", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(nearFriendId, "Maya Vance", x = 134, y = 128, z = 26, distance = 6.0),
                NearbyAvatar(skyStrangerId, "Sky Walker", x = 138, y = 128, z = 65, distance = 10.0),
                NearbyAvatar(farFriendId, "Liam Brooks", x = 178, y = 128, z = 25, distance = 50.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(420.dp).height(900.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // Filter strip is collapsed by default; accordion toggle and chips meet >= 48dp requirement.
        composeRule.onNodeWithTag("radar_filter_chip_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_filter_toggle")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_filter_all").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("radar_filter_chat").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("radar_filter_friends").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("radar_filter_same_altitude").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("radar_sort_chip").assertHeightIsAtLeast(48.dp)

        // Search filters case-insensitively and updates census header with filtered vs total count.
        composeRule.onNodeWithTag("radar_search_input").performTextInput("liam")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("1 of 3", substring = true)
        val _ = composeRule.onNodeWithTag("radar_row_$farFriendId").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_row_$nearFriendId").assertDoesNotExist()
        // Polar scope remains bound to unfiltered nearby data (nearest target is still Maya at 6m, not Liam at 50m).
        val _ = composeRule.onNodeWithText("nearest 6m", substring = true).assertIsDisplayed()

        // Clear search button has >= 48dp target and restores all rows.
        val _ = composeRule.onNodeWithTag("radar_search_clear").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_row_$nearFriendId").assertIsDisplayed()

        // Chat <=20m filter excludes Liam (50m).
        val _ = composeRule.onNodeWithTag("radar_filter_chat").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("2 of 3", substring = true)
        composeRule.onNodeWithTag("radar_row_$farFriendId").assertDoesNotExist()

        // Friends filter keeps Maya and Liam, excludes Sky Walker.
        val _ = composeRule.onNodeWithTag("radar_filter_friends").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("2 of 3", substring = true)
        composeRule.onNodeWithTag("radar_row_$skyStrangerId").assertDoesNotExist()

        // Same Altitude filter excludes Sky Walker (z=65 vs self z=25).
        val _ = composeRule.onNodeWithTag("radar_filter_same_altitude").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("2 of 3", substring = true)
        composeRule.onNodeWithTag("radar_row_$skyStrangerId").assertDoesNotExist()

        // Zero-match query shows dedicated empty state with Clear filters button.
        composeRule.onNodeWithTag("radar_search_input").performTextInput("nomatchxyz")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_avatars_filtered_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_avatars_clear_filters_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("radar_avatars_filtered_empty").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("3 avatars", substring = true)

        // Switching to object mode and back resets search/filter/sort state cleanly.
        composeRule.onNodeWithTag("radar_search_input").performTextInput("liam")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("1 of 3", substring = true)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "object")
        composeRule.waitForIdle()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("3 avatars", substring = true)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun avatarSortMenuReordersImmediatelyEvenWhenFreezeOrderIsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val zedId = UUID(0L, 6001L)
        val alphaFriendId = UUID(0L, 6002L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(Friend(id = alphaFriendId, name = "Alpha Friend", online = true, rightsGiven = 0, rightsHas = 0)),
        )
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(zedId, "Zed Close", x = 132, y = 128, z = 25, distance = 4.0),
                NearbyAvatar(alphaFriendId, "Alpha Friend", x = 168, y = 128, z = 25, distance = 40.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(720.dp).height(840.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // Expand Filters accordion, then enable Freeze Order while default Distance sort puts Zed above Alpha.
        val _ = composeRule.onNodeWithTag("radar_filter_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_toggle_freeze_order").performClick()
        composeRule.waitForIdle()
        val zedBeforeTop = composeRule.onNodeWithTag("radar_row_$zedId").fetchSemanticsNode().boundsInRoot.top
        val alphaBeforeTop = composeRule.onNodeWithTag("radar_row_$alphaFriendId").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Zed (4m) should appear above Alpha (40m) under Distance sort", zedBeforeTop < alphaBeforeTop)

        // Switch sort to Friends first while Freeze Order is active: reorder applies immediately.
        val _ = composeRule.onNodeWithTag("radar_sort_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_sort_option_friends_first")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val zedAfterTop = composeRule.onNodeWithTag("radar_row_$zedId").fetchSemanticsNode().boundsInRoot.top
        val alphaAfterTop = composeRule.onNodeWithTag("radar_row_$alphaFriendId").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Alpha Friend should move above Zed immediately when sort changes even while frozen", alphaAfterTop < zedAfterTop)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun objectModeSearchFilterChipsAndSortMenuWorkEndToEnd() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scriptedId = 801L
        val lightId = 802L
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        app.host.session.scene.putForTest(
            SimObject(
                localId = scriptedId,
                fullId = UUID(0L, scriptedId),
                pcode = PCode.PRIM,
                position = Vec3(134f, 128f, 45f),
                text = "Zebra Vendor",
                updateFlags = 0x00000004L, // FLAG_SCRIPTED
            ),
        )
        app.host.session.scene.putForTest(
            SimObject(
                localId = lightId,
                fullId = UUID(0L, lightId),
                pcode = PCode.PRIM,
                position = Vec3(158f, 128f, 25f),
                text = "Alpha Lantern",
                light = LightParams(1f, 1f, 1f, 1f, 10f, 0.75f, 0.06f),
            ),
        )

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "object")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(720.dp).height(840.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("radar_object_row_$scriptedId").fetchSemanticsNode()
                val _ = composeRule.onNodeWithTag("radar_object_row_$lightId").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        // Expand Filters accordion, then Scripted chip filters to Zebra Vendor only.
        val _ = composeRule.onNodeWithTag("radar_filter_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_object_filter_scripted").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("radar_object_row_$lightId").assertDoesNotExist()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("radar_object_row_$scriptedId").assertIsDisplayed()

        // Lights chip filters to Alpha Lantern only.
        val _ = composeRule.onNodeWithTag("radar_object_filter_lights").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("radar_object_row_$scriptedId").assertDoesNotExist()
                val _ = composeRule.onNodeWithTag("radar_object_row_$lightId").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        // Return to All and sort by Altitude: Alpha Lantern (z=25, delta=0m) moves above Zebra Vendor (z=45, delta=+20m).
        val _ = composeRule.onNodeWithTag("radar_object_filter_all").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("radar_object_row_$scriptedId").fetchSemanticsNode()
                val _ = composeRule.onNodeWithTag("radar_object_row_$lightId").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("radar_sort_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_sort_option_altitude")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val lightTop = composeRule.onNodeWithTag("radar_object_row_$lightId").fetchSemanticsNode().boundsInRoot.top
                val scriptedTop = composeRule.onNodeWithTag("radar_object_row_$scriptedId").fetchSemanticsNode().boundsInRoot.top
                lightTop < scriptedTop
            }.getOrDefault(false)
        }
    }

    @Test
    fun rlvaHideNamesAndHideLocationDisableRestrictedRadarControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetId = UUID(0L, 7001L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(NearbyAvatar(targetId, "Secret Name", x = 132, y = 128, z = 25, distance = 4.0)),
        )
        app.host.session.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(UUID(0L, 9999L), "Lock", "@shownames=n,showloc=n")
        app.host.rlvaEnabled.value = true
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(420.dp).height(900.dp)) {
                        RadarScreen(app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("radar_search_input").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("radar_filter_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("radar_filter_same_altitude").assertIsNotEnabled()

            val _ = composeRule.onNodeWithTag("radar_sort_chip").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("radar_sort_option_name").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("radar_sort_option_altitude").assertIsNotEnabled()
        } finally {
            app.host.session.rlva.clearAll()
            app.host.session.setRlvaEnabled(false)
            app.host.rlvaEnabled.value = false
        }
    }

    @Test
    fun cyberpunkRadarRendersPolarScopeAndReadoutCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetId = UUID(0L, 8801L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(targetId, "Nova Cyber", x = 136, y = 134, z = 27, distance = 10.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.requireByKey("cyber_ice"), layout = LayoutPacks.CYBERPUNK) {
                Box(Modifier.width(420.dp).height(840.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_canvas").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_ring_legend").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertIsDisplayed()
    }

    @Test
    fun radarDistanceChipColorsDifferentiateAllFourBandsWithWcagContrast() {
        val colorPalette = Palettes.requireByKey("cyber_ice")
        val colorCs = buildLinkpointColorScheme(colorPalette, LayoutPacks.DEFAULT)
        val colorLp = buildLinkpointExtraColors(colorPalette, LayoutPacks.DEFAULT)
        val colorLook = LookResolver.resolve(LayoutPacks.DEFAULT, colorCs, colorLp)
        val colorBandColors = RadarDistanceBand.entries.associateWith { band ->
            resolveRadarDistanceChipColors(
                distanceBand = band,
                parentSurface = colorLook.cardContrastSurface,
                colorScheme = colorCs,
                linkpointColors = colorLp,
            )
        }
        assertEquals(
            "All 4 distance bands must resolve distinct container colors on multi-accent palette",
            4,
            colorBandColors.values.map { it.containerColor }.toSet().size,
        )

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
            val look = LookResolver.resolve(LayoutPacks.DEFAULT, cs, lp)
            val parentSurface = look.cardContrastSurface
            val bandResults = RadarDistanceBand.entries.associateWith { band ->
                resolveRadarDistanceChipColors(
                    distanceBand = band,
                    parentSurface = parentSurface,
                    colorScheme = cs,
                    linkpointColors = lp,
                )
            }
            if (setOf(cs.primary, lp.ok, cs.tertiary).size == 3) {
                assertEquals(
                    "${palette.key}: distinct band accents must yield 4 distinct chip fills",
                    4,
                    bandResults.values.map { it.containerColor }.toSet().size,
                )
            }
            for ((band, colors) in bandResults) {
                val textRatio = ColorContrast.contrastRatio(colors.textColor, colors.effectiveBackground)
                assertTrue(
                    "${palette.key}/$band text contrast $textRatio < WCAG AA 4.5",
                    textRatio >= ColorContrast.WCAG_AA_TEXT,
                )
                val borderParentRatio = ColorContrast.contrastRatio(colors.borderColor, parentSurface)
                val borderChipRatio = ColorContrast.contrastRatio(colors.borderColor, colors.effectiveBackground)
                assertTrue(
                    "${palette.key}/$band border contrast vs parent ($borderParentRatio) and chip ($borderChipRatio) < WCAG AA 3.0",
                    borderParentRatio >= ColorContrast.WCAG_AA_CHROME &&
                        borderChipRatio >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun radarCardBorderStyleUsesBandAccentForSelectionAndPrimaryForConference() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)
            val bandAccent = lp.ok

            val selectedStyle = resolveRadarCardBorderStyle(
                look = look,
                colorScheme = cs,
                isSelected = true,
                isConferenceSelected = false,
                selectedAccentColor = bandAccent,
            )
            val conferenceStyle = resolveRadarCardBorderStyle(
                look = look,
                colorScheme = cs,
                isSelected = true,
                isConferenceSelected = true,
                selectedAccentColor = bandAccent,
            )

            when (look.look.card) {
                CardStyle.QUIET -> {
                    assertEquals(bandAccent, selectedStyle.accentBarColor)
                    assertEquals(cs.primary, conferenceStyle.accentBarColor)
                }

                CardStyle.FLAT -> {
                    assertNotNull(selectedStyle.accentBarColor)
                    assertNotNull(conferenceStyle.accentBarColor)
                    if (bandAccent != cs.primary) {
                        assertNotEquals(selectedStyle.accentBarColor, conferenceStyle.accentBarColor)
                    }
                }

                else -> {
                    assertNotNull(selectedStyle.border)
                    assertNotNull(conferenceStyle.border)
                    if (bandAccent != cs.primary) {
                        assertNotEquals(selectedStyle.border, conferenceStyle.border)
                    }
                }
            }
        }
    }

    @Test
    fun radarCardBorderStyleDelegatesTerminalWireframeAndHighContrastEmphasisWidth() {
        val terminalPack = LayoutPacks.TERMINAL
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, terminalPack)
            val lp = buildLinkpointExtraColors(palette, terminalPack)
            val look = LookResolver.resolve(terminalPack, cs, lp)

            val unselected = resolveRadarCardBorderStyle(
                look = look,
                colorScheme = cs,
                isSelected = false,
            )
            val unselectedBorder = requireNotNull(unselected.border) {
                "${palette.key}: unselected Terminal radar card must provide a border"
            }
            assertEquals(
                "${palette.key}: unselected Terminal radar card must delegate to look.cardBorder",
                look.cardBorder,
                unselectedBorder,
            )
            assertEquals(1.dp, unselectedBorder.width)
            assertEquals(cs.primary, look.rawBorderColor)
            assertNull(unselected.borderColor)
            assertNull(unselected.accentBarColor)

            val selected = resolveRadarCardBorderStyle(
                look = look,
                colorScheme = cs,
                isSelected = true,
                selectedAccentColor = lp.ok,
            )
            val selectedBorder = requireNotNull(selected.border) {
                "${palette.key}: selected Terminal radar card must provide a border"
            }
            assertEquals(
                "${palette.key}: standard Terminal selected radar card must preserve 1dp wireframe width",
                look.emphasisBorderWidth(),
                selectedBorder.width,
            )
            assertEquals(1.dp, selectedBorder.width)

            val hcCs = buildLinkpointColorScheme(palette, terminalPack, highContrast = true)
            val hcLp = buildLinkpointExtraColors(palette, terminalPack, highContrast = true)
            val hcLook = LookResolver.resolve(terminalPack, hcCs, hcLp, highContrast = true)

            val hcUnselected = resolveRadarCardBorderStyle(
                look = hcLook,
                colorScheme = hcCs,
                isSelected = false,
            )
            val hcSelected = resolveRadarCardBorderStyle(
                look = hcLook,
                colorScheme = hcCs,
                isSelected = true,
                selectedAccentColor = hcLp.ok,
            )
            val hcConference = resolveRadarCardBorderStyle(
                look = hcLook,
                colorScheme = hcCs,
                isSelected = false,
                isConferenceSelected = true,
                selectedAccentColor = hcLp.ok,
            )
            val hcUnselectedBorder = requireNotNull(hcUnselected.border)
            val hcSelectedBorder = requireNotNull(hcSelected.border)
            val hcConferenceBorder = requireNotNull(hcConference.border)
            assertEquals(hcLook.cardBorder, hcUnselectedBorder)
            assertEquals(2.dp, hcUnselectedBorder.width)
            assertTrue(
                "${palette.key}: High Contrast selected radar border (${hcSelectedBorder.width}) must exceed 2.dp",
                hcSelectedBorder.width > hcUnselectedBorder.width,
            )
            assertEquals(hcLook.controlBorderWidth + 1.dp, hcSelectedBorder.width)
            assertEquals(hcSelectedBorder.width, hcConferenceBorder.width)
        }

        // Non-wireframe packs use look.emphasisBorderWidth() (2.dp) in standard mode and >2.dp in High Contrast.
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.COMPACT, LayoutPacks.SKEUOMORPH, LayoutPacks.PIP_BOY)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)
            val selectedBorder = requireNotNull(resolveRadarCardBorderStyle(look, cs, isSelected = true).border)
            assertEquals("${pack.key}: standard selected width", look.emphasisBorderWidth(), selectedBorder.width)

            val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcLp = buildLinkpointExtraColors(palette, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcLp, highContrast = true)
            val hcUnselectedBorder = requireNotNull(resolveRadarCardBorderStyle(hcLook, hcCs, isSelected = false).border)
            val hcSelectedBorder = requireNotNull(resolveRadarCardBorderStyle(hcLook, hcCs, isSelected = true).border)
            assertEquals(hcLook.cardBorder, hcUnselectedBorder)
            assertEquals(2.dp, hcUnselectedBorder.width)
            assertTrue(
                "${pack.key}: High Contrast selected width must exceed unselected 2.dp border",
                hcSelectedBorder.width > hcUnselectedBorder.width,
            )
        }
    }

    @Test
    fun radarScreenRendersFourDistanceBandsAndInvalidDistanceFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val whisperId = UUID(0L, 9101L)
        val chatId = UUID(0L, 9102L)
        val shoutId = UUID(0L, 9103L)
        val farId = UUID(0L, 9104L)
        val invalidId = UUID(0L, 9105L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(whisperId, "Maya Vance", x = 132, y = 132, z = 28, distance = 9.9),
                NearbyAvatar(chatId, "Kira Solis", x = 112, y = 128, z = 25, distance = 10.1),
                NearbyAvatar(shoutId, "Devon Kael", x = 169, y = 87, z = 21, distance = 58.0),
                NearbyAvatar(farId, "Alex Resident", x = 128, y = 250, z = 37, distance = 142.0),
                NearbyAvatar(invalidId, "Unknown Distance", x = 128, y = 128, z = 25, distance = -5.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(420.dp).height(900.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val expectedRows = listOf(
            Triple(whisperId, "10m", R.string.radar_band_whisper),
            Triple(chatId, "10m", R.string.radar_band_chat),
            Triple(shoutId, "58m", R.string.radar_band_shout),
            Triple(farId, "142m", R.string.radar_band_far),
            Triple(invalidId, "—", R.string.system_dialog_unknown_fallback),
        )
        val avatarListMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        for ((avatarId, distanceLabel, bandLabelRes) in expectedRows) {
            val _ = composeRule.onNode(avatarListMatcher).performScrollToNode(hasTestTag("radar_row_$avatarId"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("radar_row_$avatarId").assertIsDisplayed()
            val bandLabel = app.getString(bandLabelRes)
            val inRow = hasAnyAncestor(hasTestTag("radar_row_$avatarId"))
            val _ = composeRule.onNode(inRow and hasText(distanceLabel), useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNode(inRow and hasText(bandLabel), useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNode(inRow and hasTestTag("radar_distance_chip"), useUnmergedTree = true)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, bandLabel))
        }
    }

    @Test
    fun avatarRowExpandsPrimaryActionsFirstAndMoreToggleRevealsSecondaryActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetId = UUID(0L, 9201L)
        val otherId = UUID(0L, 9202L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(targetId, "Maya Vance", x = 132, y = 132, z = 28, distance = 6.0),
                NearbyAvatar(otherId, "Kira Solis", x = 112, y = 128, z = 25, distance = 16.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(420.dp).height(900.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val primaryTags = listOf(
            "radar_action_profile",
            "radar_action_im",
            "radar_action_track",
            "radar_action_teleport",
            "radar_action_offer",
        )
        val secondaryTags = listOf(
            "radar_action_request",
            "radar_action_follow",
            "radar_action_lookat",
            "radar_action_walk",
            "radar_action_friend",
            "radar_action_pay",
            "radar_action_mark",
        )

        // Default expansion shows the 5 primary chips plus More (no inline secondary or moderation chips).
        val _ = composeRule.onNodeWithTag("radar_row_$targetId").performScrollTo().performClick()
        composeRule.waitForIdle()

        for (tag in primaryTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        val _ = composeRule.onNodeWithTag("radar_action_more_$targetId").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("radar_moderation_toggle_$targetId").assertDoesNotExist()
        for (tag in secondaryTags) {
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
        }

        // Tapping More opens the modal overflow sheet revealing all 7 secondary chips.
        val _ = composeRule.onNodeWithTag("radar_action_more_$targetId").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_avatar_overflow_sheet_$targetId").assertIsDisplayed()
        for (tag in secondaryTags) {
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
        }

        // Closing the overflow sheet hides secondary chips again.
        val _ = composeRule.onNodeWithTag("radar_avatar_overflow_close").performClick()
        composeRule.waitForIdle()

        for (tag in secondaryTags) {
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
        }

        // An already-active follow must be stoppable without expanding More. No connection is
        // necessary to stop local autopilot, and the shared chip retains its touch target.
        val originalAutoPilot = app.host.session.autoPilot.value
        try {
            setAutoPilotState(app.host.session, AutoPilotState.Following(targetId, "Maya Vance", 6f))
            composeRule.waitForIdle()
            val stop = composeRule.onNodeWithTag("radar_action_follow")
                .performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = stop.assertContentDescriptionContains(
                app.getString(R.string.social_people_stop),
                substring = true,
            )
            composeRule.onNodeWithTag("radar_action_request").assertDoesNotExist()
            val _ = stop.performClick()
            composeRule.waitForIdle()
            assertEquals(AutoPilotState.Idle, app.host.session.autoPilot.value)
            composeRule.onNodeWithTag("radar_action_follow").assertDoesNotExist()
        } finally {
            setAutoPilotState(app.host.session, originalAutoPilot)
        }

        // Switching to another avatar starts with overflow sheet closed.
        val _ = composeRule.onNodeWithTag("radar_row_$otherId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_action_more_$otherId").performScrollTo().assertIsDisplayed()
        for (tag in secondaryTags) {
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
        }
    }
}

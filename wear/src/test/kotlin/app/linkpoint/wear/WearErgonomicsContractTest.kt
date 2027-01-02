package app.linkpoint.wear

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.wear.compose.material3.Text
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.wear.WearGestureItem
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatMessage
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearQuickRoutineItem
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.core.wear.WearSavedOutfitItem
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.ui.LocalWearUiAudioFeedback
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import app.linkpoint.wear.ui.WearDestination
import app.linkpoint.wear.ui.WearLeadingIconDrawableResKey
import app.linkpoint.wear.ui.WearPrimaryActionChip
import app.linkpoint.wear.ui.WearPrimaryCompactChip
import app.linkpoint.wear.ui.WearSpacingTokens
import app.linkpoint.wear.ui.WearUiAudioCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WearErgonomicsContractTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `spacing tokens match wearable ergonomics percentage and dp contract`() {
        assertEquals(4.dp, WearSpacingTokens.ListItemSpacing)
        assertEquals(8.dp, WearSpacingTokens.SectionSpacing)
        assertEquals(6.dp, WearSpacingTokens.BinaryActionGap)
        assertEquals(48.dp, WearSpacingTokens.MinTouchTarget)
        assertEquals(18.dp, WearSpacingTokens.LeadingIconSize)
        assertEquals(8.dp, WearSpacingTokens.LeadingIconGap)
        assertEquals(210, WearSpacingTokens.BinaryActionStackThresholdDp)

        listOf(192, 210, 227).forEach { viewportDp ->
            val padding = WearSpacingTokens.screenContentPadding(
                screenWidthDp = viewportDp,
                screenHeightDp = viewportDp,
            )
            val expectedHorizontal = viewportDp * 0.052f
            val expectedTop = viewportDp * 0.125f
            val expectedBottom = viewportDp * 0.16f

            assertEquals(
                "Horizontal start inset mismatch for ${viewportDp}dp",
                expectedHorizontal,
                padding.calculateStartPadding(LayoutDirection.Ltr).value,
                0.01f,
            )
            assertEquals(
                "Horizontal end inset mismatch for ${viewportDp}dp",
                expectedHorizontal,
                padding.calculateEndPadding(LayoutDirection.Ltr).value,
                0.01f,
            )
            assertEquals(
                "Top inset mismatch for ${viewportDp}dp",
                expectedTop,
                padding.calculateTopPadding().value,
                0.01f,
            )
            assertEquals(
                "Bottom inset mismatch for ${viewportDp}dp",
                expectedBottom,
                padding.calculateBottomPadding().value,
                0.01f,
            )
        }
    }

    @Test
    fun `overview renders canonical section headers and 18dp leading icons on primary chips`() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 1,
            voiceActive = true,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { WearCommandResult.Sent },
            )
        }

        val expectedHeaders = listOf(
            WearCompanionTestTags.SECTION_PRESENCE_VOICE,
            WearCompanionTestTags.SECTION_COMPANION,
            WearCompanionTestTags.SECTION_SAFETY_WATCH,
        )
        expectedHeaders.forEach { headerTag ->
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(headerTag))
            composeRule.onNodeWithTag(headerTag).assertIsDisplayed()
        }

        val primaryChipsWithIcons = listOf(
            WearCompanionTestTags.VOICE_MUTE_CHIP to "voice_mute",
            WearCompanionTestTags.AWAY_CHIP to "presence_away",
            WearCompanionTestTags.BUSY_CHIP to "presence_busy",
            WearCompanionTestTags.NAV_IM_CHIP to "nav_im",
            WearCompanionTestTags.NAV_OFFERS_CHIP to "nav_offers",
            WearCompanionTestTags.NAV_RADAR_CHIP to "nav_radar",
            WearCompanionTestTags.NAV_ROUTINES_CHIP to "nav_routines",
            WearCompanionTestTags.NAV_OUTFITS_CHIP to "nav_outfits",
            WearCompanionTestTags.NAV_CAMERA_CHIP to "nav_camera",
            WearCompanionTestTags.NAV_LOCAL_CHAT_CHIP to "nav_local_chat",
            WearCompanionTestTags.NAV_EMOTES_CHIP to "nav_emotes",
            WearCompanionTestTags.TELEPORT_HOME_CHIP to "teleport_home",
            WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP to "watch_audio",
            WearCompanionTestTags.OFF_WRIST_AWAY_CHIP to "off_wrist_away",
        )
        primaryChipsWithIcons.forEach { (chipTag, iconKey) ->
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(chipTag))
            val iconNode = composeRule.onNodeWithTag(
                "${WearCompanionTestTags.CHIP_ICON_PREFIX}$iconKey",
                useUnmergedTree = true,
            )
            iconNode.assertIsDisplayed()
            val iconBounds = iconNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected leading icon $iconKey width >= 17.5dp, got ${iconBounds.width}",
                iconBounds.width >= 17.5.dp,
            )
            assertTrue(
                "Expected leading icon $iconKey height >= 17.5dp, got ${iconBounds.height}",
                iconBounds.height >= 17.5.dp,
            )
        }
    }

    @Test
    fun `offers actions stack vertically with 48dp minimum height on 192dp round viewport`() {
        RuntimeEnvironment.setQualifiers("w192dp-h192dp-round")
        val offerId = "offer-192"
        val offersSnapshot = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = offerId,
                    kind = WearOfferKind.FRIEND,
                    fromName = "Alice",
                    messagePreview = "Add me as a friend",
                ),
            ),
            totalCount = 1,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                pendingOffers = offersSnapshot,
                initialDestination = WearDestination.OFFERS,
                onCommand = { WearCommandResult.Sent },
            )
        }

        val acceptTag = "${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}$offerId"
        val declineTag = "${WearCompanionTestTags.OFFER_DECLINE_PREFIX}$offerId"

        composeRule.onNode(hasScrollAction()).performScrollToKey("offer_actions_$offerId")
        val acceptNode = composeRule.onNodeWithTag(acceptTag).assertIsDisplayed()
        val declineNode = composeRule.onNodeWithTag(declineTag).assertIsDisplayed()
        val acceptBounds = acceptNode.getUnclippedBoundsInRoot()
        val declineBounds = declineNode.getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Accept button height >= 48dp on 192dp watch, got ${acceptBounds.height}",
            acceptBounds.height >= 47.5.dp,
        )
        assertTrue(
            "Expected Decline button height >= 48dp on 192dp watch, got ${declineBounds.height}",
            declineBounds.height >= 47.5.dp,
        )
        assertTrue(
            "Expected vertical stacking on 192dp watch (accept bottom=${acceptBounds.bottom}, decline top=${declineBounds.top})",
            acceptBounds.bottom <= declineBounds.top,
        )
        assertTrue(
            "Expected Accept button within 192dp viewport (left=${acceptBounds.left}, right=${acceptBounds.right})",
            acceptBounds.left >= 0.dp && acceptBounds.right <= 192.dp,
        )
        assertTrue(
            "Expected Decline button within 192dp viewport (left=${declineBounds.left}, right=${declineBounds.right})",
            declineBounds.left >= 0.dp && declineBounds.right <= 192.dp,
        )

        composeRule.onNodeWithTag(
            "${WearCompanionTestTags.CHIP_ICON_PREFIX}offer_decline_$offerId",
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun `offers actions stack vertically when fontScale is 1_3x or larger`() {
        val offerId = "offer-font-scale"
        val offersSnapshot = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = offerId,
                    kind = WearOfferKind.GROUP_INVITE,
                    fromName = "Builder's Guild",
                    messagePreview = "Join our group",
                ),
            ),
            totalCount = 1,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    pendingOffers = offersSnapshot,
                    initialDestination = WearDestination.OFFERS,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        val acceptTag = "${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}$offerId"
        val declineTag = "${WearCompanionTestTags.OFFER_DECLINE_PREFIX}$offerId"

        composeRule.onNode(hasScrollAction()).performScrollToKey("offer_actions_$offerId")
        val acceptBounds = composeRule.onNodeWithTag(acceptTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val declineBounds = composeRule.onNodeWithTag(declineTag).assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue(
            "Expected vertical stacking at 1.3x font scale (accept bottom=${acceptBounds.bottom}, decline top=${declineBounds.top})",
            acceptBounds.bottom <= declineBounds.top,
        )
        assertTrue(
            "Expected Accept button height >= 48dp at 1.3x font scale, got ${acceptBounds.height}",
            acceptBounds.height >= 47.5.dp,
        )
        assertTrue(
            "Expected Decline button height >= 48dp at 1.3x font scale, got ${declineBounds.height}",
            declineBounds.height >= 47.5.dp,
        )
    }

    @Test
    fun `sub-screens omit bottom back chip and support swipe-to-dismiss back to overview`() {
        val unreadIms = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "peer-1",
                    peerName = "Alice Resident",
                    lastMessagePreview = "Ready to teleport?",
                    unreadCount = 1,
                ),
            ),
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern", unreadImCount = 1),
                unreadIms = unreadIms,
                onCommand = { WearCommandResult.Sent },
            )
        }

        val subScreenNavs = listOf(
            WearCompanionTestTags.NAV_IM_CHIP to WearCompanionTestTags.IM_LIST,
            WearCompanionTestTags.NAV_OFFERS_CHIP to WearCompanionTestTags.OFFERS_LIST,
            WearCompanionTestTags.NAV_RADAR_CHIP to WearCompanionTestTags.RADAR_LIST,
            WearCompanionTestTags.NAV_ROUTINES_CHIP to WearCompanionTestTags.ROUTINES_LIST,
            WearCompanionTestTags.NAV_OUTFITS_CHIP to WearCompanionTestTags.OUTFITS_LIST,
            WearCompanionTestTags.NAV_CAMERA_CHIP to WearCompanionTestTags.CAMERA_LIST,
            WearCompanionTestTags.NAV_LOCAL_CHAT_CHIP to WearCompanionTestTags.LOCAL_CHAT_LIST,
            WearCompanionTestTags.NAV_EMOTES_CHIP to WearCompanionTestTags.EMOTES_LIST,
        )

        subScreenNavs.forEach { (navChipTag, listTag) ->
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(navChipTag))
            composeRule.onNodeWithTag(navChipTag).performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(listTag).assertIsDisplayed()
            assertEquals(
                "Expected no BACK_CHIP on $listTag",
                0,
                composeRule.onAllNodesWithTag(WearCompanionTestTags.BACK_CHIP).fetchSemanticsNodes().size,
            )

            // Also verify nested IM thread screen has no BACK_CHIP before swiping back.
            if (navChipTag == WearCompanionTestTags.NAV_IM_CHIP) {
                val threadTag = "${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1"
                composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
                composeRule.onNodeWithTag(threadTag).performClick()
                composeRule.waitForIdle()
                assertEquals(
                    "Expected no BACK_CHIP on IM thread screen",
                    0,
                    composeRule.onAllNodesWithTag(WearCompanionTestTags.BACK_CHIP).fetchSemanticsNodes().size,
                )
                composeRule.onNodeWithTag(WearCompanionTestTags.IM_LIST).performTouchInput { swipeRight() }
                composeRule.waitForIdle()
            }

            composeRule.onNodeWithTag(listTag).performTouchInput { swipeRight() }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()
        }
    }

    private fun assertPrimaryChipLeadingIcon(
        scrollKey: String,
        chipTag: String,
        iconKey: String,
        expectedDrawableRes: Int,
    ) {
        composeRule.onNode(hasScrollAction()).performScrollToKey(scrollKey)
        composeRule.waitForIdle()
        val chipNode = composeRule.onNodeWithTag(chipTag).assertIsDisplayed()
        val semanticsNode = chipNode.fetchSemanticsNode()
        val touchHeight = with(semanticsNode.layoutInfo.density) {
            semanticsNode.touchBoundsInRoot.height.toDp()
        }
        assertTrue(
            "Expected primary chip $chipTag touch target height >= 48dp, got $touchHeight",
            touchHeight >= 47.5.dp,
        )

        val iconNode = composeRule.onNodeWithTag(
            "${WearCompanionTestTags.CHIP_ICON_PREFIX}$iconKey",
            useUnmergedTree = true,
        )
        iconNode.assertIsDisplayed()
        val iconSemantics = iconNode.fetchSemanticsNode().config
        assertNull(
            "Expected leading icon $iconKey to keep contentDescription = null",
            iconSemantics.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            "Expected leading icon $iconKey drawable resource mismatch",
            expectedDrawableRes,
            iconSemantics.getOrNull(WearLeadingIconDrawableResKey),
        )
        val iconBounds = iconNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected leading icon $iconKey width >= 17.5dp, got ${iconBounds.width}",
            iconBounds.width >= 17.5.dp,
        )
        assertTrue(
            "Expected leading icon $iconKey height >= 17.5dp, got ${iconBounds.height}",
            iconBounds.height >= 17.5.dp,
        )
    }

    @Test
    fun `overview uses distinct monochrome drawables for NAV_IM_CHIP and NAV_LOCAL_CHAT_CHIP on 192dp round at 1_3x font scale`() {
        RuntimeEnvironment.setQualifiers("w192dp-h192dp-round")
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 1,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    localChat = WearLocalChatSnapshot(
                        connected = true,
                        messages = listOf(WearLocalChatMessage(1L, "Alice", "Hello!", 1_000L)),
                    ),
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.NAV_IM_CHIP,
            chipTag = WearCompanionTestTags.NAV_IM_CHIP,
            iconKey = "nav_im",
            expectedDrawableRes = R.drawable.ic_wear_chat,
        )
        val imDrawableRes = composeRule.onNodeWithTag(
            "${WearCompanionTestTags.CHIP_ICON_PREFIX}nav_im",
            useUnmergedTree = true,
        ).fetchSemanticsNode().config.getOrNull(WearLeadingIconDrawableResKey)

        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.NAV_LOCAL_CHAT_CHIP,
            chipTag = WearCompanionTestTags.NAV_LOCAL_CHAT_CHIP,
            iconKey = "nav_local_chat",
            expectedDrawableRes = R.drawable.ic_wear_local_chat,
        )
        val localChatDrawableRes = composeRule.onNodeWithTag(
            "${WearCompanionTestTags.CHIP_ICON_PREFIX}nav_local_chat",
            useUnmergedTree = true,
        ).fetchSemanticsNode().config.getOrNull(WearLeadingIconDrawableResKey)

        assertNotEquals(
            "NAV_IM_CHIP and NAV_LOCAL_CHAT_CHIP must not share the same leading icon drawable",
            imDrawableRes,
            localChatDrawableRes,
        )
    }

    @Test
    fun `camera sub-screen renders 18dp monochrome leading icons on 192dp round at 1_3x font scale`() {
        RuntimeEnvironment.setQualifiers("w192dp-h192dp-round")
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    initialDestination = WearDestination.CAMERA,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.CAMERA_SHUTTER_CHIP,
            chipTag = WearCompanionTestTags.CAMERA_SHUTTER_CHIP,
            iconKey = "camera_shutter",
            expectedDrawableRes = R.drawable.ic_wear_camera,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.CAMERA_TIMER_CHIP,
            chipTag = WearCompanionTestTags.CAMERA_TIMER_CHIP,
            iconKey = "camera_timer",
            expectedDrawableRes = R.drawable.ic_wear_timer,
        )
    }

    @Test
    fun `routines sub-screen renders 18dp monochrome leading icons on 192dp round at 1_3x font scale`() {
        RuntimeEnvironment.setQualifiers("w192dp-h192dp-round")
        val routinesSnapshot = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(
                WearQuickRoutineItem(id = "r1", name = "Arrive Home", summary = "2 steps"),
            ),
            runState = WearRoutineRunState.RUNNING,
            activeRoutineId = "r1",
            activeRoutineName = "Arrive Home",
            stepIndex = 1,
            totalSteps = 2,
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    routines = routinesSnapshot,
                    initialDestination = WearDestination.ROUTINES,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.ROUTINES_STOP_CHIP,
            chipTag = WearCompanionTestTags.ROUTINES_STOP_CHIP,
            iconKey = "routines_stop",
            expectedDrawableRes = R.drawable.ic_wear_stop,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = "r1",
            chipTag = "${WearCompanionTestTags.ROUTINE_ITEM_PREFIX}r1",
            iconKey = "routine_r1",
            expectedDrawableRes = R.drawable.ic_wear_routines,
        )
    }

    @Test
    fun `im thread sub-screen renders 18dp monochrome leading icons on 192dp round at 1_3x font scale`() {
        RuntimeEnvironment.setQualifiers("w192dp-h192dp-round")
        val unreadIms = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "peer-1",
                    peerName = "Alice Resident",
                    lastMessagePreview = "Ready to teleport?",
                    unreadCount = 1,
                ),
            ),
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern", unreadImCount = 1),
                    unreadIms = unreadIms,
                    initialDestination = WearDestination.IM,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        composeRule.onNode(hasScrollAction()).performScrollToKey("peer-1")
        composeRule.onNodeWithTag("${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1").performClick()
        composeRule.waitForIdle()

        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.IM_DICTATE_CHIP,
            chipTag = WearCompanionTestTags.IM_DICTATE_CHIP,
            iconKey = "im_dictate",
            expectedDrawableRes = R.drawable.ic_wear_voice_mic,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = "im_canned_0",
            chipTag = "${WearCompanionTestTags.IM_CANNED_CHIP_PREFIX}On my way",
            iconKey = "im_canned_0",
            expectedDrawableRes = R.drawable.ic_wear_reply,
        )
    }

    @Test
    fun `outfits sub-screen renders 18dp monochrome leading icons on 192dp round at 1_3x font scale`() {
        RuntimeEnvironment.setQualifiers("w192dp-h192dp-round")
        val outfitsSnapshot = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = "f1",
            activeOutfitTitle = "Formal",
            outfits = listOf(
                WearSavedOutfitItem(folderId = "f1", name = "Formal"),
                WearSavedOutfitItem(folderId = "f2", name = "Casual"),
            ),
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    savedOutfits = outfitsSnapshot,
                    initialDestination = WearDestination.OUTFITS,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        assertPrimaryChipLeadingIcon(
            scrollKey = "f1",
            chipTag = "${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}f1",
            iconKey = "outfit_f1",
            expectedDrawableRes = R.drawable.ic_wear_confirm,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = "f2",
            chipTag = "${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}f2",
            iconKey = "outfit_f2",
            expectedDrawableRes = R.drawable.ic_wear_outfits,
        )
    }

    @Test
    fun `local chat sub-screen renders 18dp monochrome leading icons on 192dp round at 1_3x font scale`() {
        RuntimeEnvironment.setQualifiers("w192dp-h192dp-round")
        val localChatSnapshot = WearLocalChatSnapshot(
            connected = true,
            messages = listOf(
                WearLocalChatMessage(1L, "Alice Resident", "See you at the plaza!", 1_000L),
            ),
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    localChat = localChatSnapshot,
                    initialDestination = WearDestination.LOCAL_CHAT,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.LOCAL_CHAT_DICTATE_CHIP,
            chipTag = WearCompanionTestTags.LOCAL_CHAT_DICTATE_CHIP,
            iconKey = "local_chat_dictate",
            expectedDrawableRes = R.drawable.ic_wear_voice_mic,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP,
            chipTag = WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP,
            iconKey = "local_chat_mode",
            expectedDrawableRes = R.drawable.ic_wear_volume_on,
        )
        composeRule.onNodeWithTag(WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP).performClick()
        composeRule.waitForIdle()
        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP,
            chipTag = WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP,
            iconKey = "local_chat_mode",
            expectedDrawableRes = R.drawable.ic_wear_volume_off,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = "local_chat_quick_0",
            chipTag = "${WearCompanionTestTags.LOCAL_CHAT_QUICK_PREFIX}0",
            iconKey = "local_chat_quick_0",
            expectedDrawableRes = R.drawable.ic_wear_reply,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.LOCAL_CHAT_EMOTES_CHIP,
            chipTag = WearCompanionTestTags.LOCAL_CHAT_EMOTES_CHIP,
            iconKey = "local_chat_emotes",
            expectedDrawableRes = R.drawable.ic_wear_emotes,
        )
    }

    @Test
    fun `emotes sub-screen renders 18dp monochrome leading icons on 192dp round at 1_3x font scale`() {
        RuntimeEnvironment.setQualifiers("w192dp-h192dp-round")
        val gesturesSnapshot = WearGesturesSnapshot(
            connected = true,
            gestures = listOf(
                WearGestureItem(
                    itemId = "g1",
                    name = "Wave Hello",
                    trigger = "/wave",
                ),
            ),
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    activeGestures = gesturesSnapshot,
                    initialDestination = WearDestination.EMOTES,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        assertPrimaryChipLeadingIcon(
            scrollKey = "g1",
            chipTag = "${WearCompanionTestTags.EMOTE_GESTURE_PREFIX}g1",
            iconKey = "emote_gesture_g1",
            expectedDrawableRes = R.drawable.ic_wear_emotes,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = "wave",
            chipTag = "${WearCompanionTestTags.EMOTE_BUILTIN_PREFIX}wave",
            iconKey = "emote_builtin_wave",
            expectedDrawableRes = R.drawable.ic_wear_emotes,
        )
        assertPrimaryChipLeadingIcon(
            scrollKey = WearCompanionTestTags.EMOTES_AUTO_AWAY_PILL,
            chipTag = WearCompanionTestTags.EMOTES_AUTO_AWAY_PILL,
            iconKey = "emotes_auto_away",
            expectedDrawableRes = R.drawable.ic_wear_watch,
        )
    }

    @Test
    fun `shared primary chip primitives preserve click audio cues`() {
        val cues = mutableListOf<WearUiAudioCue>()
        var actionClicks = 0
        var compactClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { cues.add(it) }) {
                Column {
                    WearPrimaryActionChip(
                        onClick = { actionClicks++ },
                        iconRes = R.drawable.ic_wear_camera,
                        iconTagKey = "test_action",
                        label = { Text("Shutter") },
                        modifier = Modifier.testTag("test_primary_action_chip"),
                    )
                    WearPrimaryCompactChip(
                        onClick = { compactClicks++ },
                        iconRes = R.drawable.ic_wear_emotes,
                        iconTagKey = "test_compact",
                        label = { Text("Emotes") },
                        modifier = Modifier.testTag("test_primary_compact_chip"),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("test_primary_action_chip").performClick()
        composeRule.onNodeWithTag("test_primary_compact_chip").performClick()

        assertEquals(1, actionClicks)
        assertEquals(1, compactClicks)
        assertEquals(listOf(WearUiAudioCue.CLICK, WearUiAudioCue.CLICK), cues)
    }
}

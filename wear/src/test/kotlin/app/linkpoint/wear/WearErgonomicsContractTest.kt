package app.linkpoint.wear

import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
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
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import app.linkpoint.wear.ui.WearDestination
import app.linkpoint.wear.ui.WearSpacingTokens
import org.junit.Assert.assertEquals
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
}

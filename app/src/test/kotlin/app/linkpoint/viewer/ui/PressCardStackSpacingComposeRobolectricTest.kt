package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.viewer.CompanionAltState
import app.linkpoint.viewer.CompanionInboxItem
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import kotlin.math.abs

/**
 * Behavioral Robolectric Compose tests verifying that the seven primary card stacks use
 * `look.cardStackSpacing` (0.dp under Press while retaining density `listSpacing` on non-Press),
 * preserve header-to-list separation in mixed lists (`NotificationCenterUi` and `GridSearchScreen`),
 * and render `SearchResultCard` with `ThemedCard` hairline rule resolution under Press.
 */
@RunWith(RobolectricTestRunner::class)
class PressCardStackSpacingComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        createdHosts.forEach { it.close() }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp)).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun imInboxListStacksFlushOnPressAndPreservesListSpacingOnDefault() {
        val host = createHost("press_im_inbox_spacing_test")
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val peerA = UUID.fromString("00000000-0000-4000-8000-000000000011")
        val peerB = UUID.fromString("00000000-0000-4000-8000-000000000012")
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Alice Vance",
                    text = "First thread message",
                    sessionId = Messages.imSessionId(selfId, peerA),
                    timestampMs = 1_700_000_002_000L,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerB,
                    fromName = "Bob Sterling",
                    text = "Second thread message",
                    sessionId = Messages.imSessionId(selfId, peerB),
                    timestampMs = 1_700_000_001_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        var activePack by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val pressRowA = composeRule.onNodeWithTag("im_thread_row_$peerA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressRowB = composeRule.onNodeWithTag("im_thread_row_$peerB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressRowB.top.value - pressRowA.bottom.value
        assertTrue("Expected 0dp gap between IM cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnUiThread { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultRowA = composeRule.onNodeWithTag("im_thread_row_$peerA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultRowB = composeRule.onNodeWithTag("im_thread_row_$peerB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultRowB.top.value - defaultRowA.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press IM cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun groupConversationsListStacksFlushOnPressAndPreservesListSpacingOnDefault() {
        val host = createHost("press_group_conversations_spacing_test")
        val groupA = UUID.fromString("00000000-0000-4000-8000-000000000021")
        val groupB = UUID.fromString("00000000-0000-4000-8000-000000000022")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(id = groupA, name = "Alpha Builders", acceptNotices = true),
                GroupInfo(id = groupB, name = "Beta Sailors", acceptNotices = true),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

        var activePack by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val pressRowA = composeRule.onNodeWithTag("group_chat_item_$groupA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressRowB = composeRule.onNodeWithTag("group_chat_item_$groupB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressRowB.top.value - pressRowA.bottom.value
        assertTrue("Expected 0dp gap between group cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnUiThread { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultRowA = composeRule.onNodeWithTag("group_chat_item_$groupA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultRowB = composeRule.onNodeWithTag("group_chat_item_$groupB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultRowB.top.value - defaultRowA.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press group cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun notificationHubListStacksCardsFlushOnPressWhilePreservingSummaryBannerGap() {
        val host = createHost("press_notification_hub_spacing_test")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "system")
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = "notif-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Restart",
                    body = "Restarting in 5 minutes.",
                    timestampMs = 1_700_000_002_000L,
                ),
                NotificationRecord(
                    id = "notif-2",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Parcel Notice",
                    body = "Parcel permissions updated.",
                    timestampMs = 1_700_000_001_000L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                NoticesScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val bannerBounds = composeRule.onNodeWithTag("notices_summary_banner").assertIsDisplayed().getUnclippedBoundsInRoot()
        val cardNodes = composeRule.onAllNodesWithTag("notification_card_simulator_alert")
        val card0 = cardNodes[0].assertIsDisplayed().getUnclippedBoundsInRoot()
        val card1 = cardNodes[1].assertIsDisplayed().getUnclippedBoundsInRoot()

        val bannerToFirstCardGap = card0.top.value - bannerBounds.bottom.value
        assertTrue(
            "Expected explicit separation (>= 8dp) below NotificationHubSummaryBanner on Press, actual=$bannerToFirstCardGap dp",
            bannerToFirstCardGap >= 8f,
        )
        val cardGap = card1.top.value - card0.bottom.value
        assertTrue(
            "Expected 0dp gap between notification cards on Press, actual=$cardGap dp",
            abs(cardGap) <= 1f,
        )
    }

    @Test
    fun blockedListStacksCardsFlushOnPress() {
        val host = createHost("press_blocked_list_spacing_test")
        val residentA = UUID.fromString("11111111-2222-4333-8444-555555555551")
        val residentB = UUID.fromString("11111111-2222-4333-8444-555555555552")
        setSessionFlow(
            host.session,
            "_muteList",
            listOf(
                MuteEntry(residentA, "Alex Mercer", MuteType.AGENT, MuteFlags.DEFAULT),
                MuteEntry(residentB, "Casey Quinn", MuteType.AGENT, MuteFlags.DEFAULT),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                BlockedListScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val cardA = composeRule.onNodeWithTag("blocked_mute_card_${residentA}_Alex Mercer")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val cardB = composeRule.onNodeWithTag("blocked_mute_card_${residentB}_Casey Quinn")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val gap = cardB.top.value - cardA.bottom.value
        assertTrue("Expected 0dp gap between blocked list cards on Press, actual=$gap dp", abs(gap) <= 1f)
    }

    @Test
    fun gridSearchListStacksResultCardsFlushOnPressWhilePreservingHeaderSeparation() {
        val host = createHost("press_grid_search_spacing_test")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                tab = GridSearchTab.PLACES,
                query = "Welcome",
                hasSearched = true,
                places = listOf(
                    DirPlaceResult(
                        parcelId = UUID.fromString("00000000-0000-4000-8000-000000000031"),
                        name = "Caledon Oxbridge University",
                        forSale = false,
                        auction = false,
                        dwell = 4820f,
                    ),
                    DirPlaceResult(
                        parcelId = UUID.fromString("00000000-0000-4000-8000-000000000032"),
                        name = "Ahern Welcome Area",
                        forSale = false,
                        auction = false,
                        dwell = 3210f,
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                GridSearchScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val bannerBounds = composeRule.onNodeWithTag("grid_search_reconnecting_banner")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inputBounds = composeRule.onNodeWithTag("grid_search_input")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val summaryBounds = composeRule.onNodeWithTag("grid_search_results_summary")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val resultCards = composeRule.onAllNodesWithTag("grid_search_result_card")
        val card0 = resultCards[0].assertIsDisplayed().getUnclippedBoundsInRoot()
        val card1 = resultCards[1].assertIsDisplayed().getUnclippedBoundsInRoot()

        val bannerGap = inputBounds.top.value - bannerBounds.bottom.value
        assertTrue(
            "Expected explicit separation (>= 5dp) below grid_search_reconnecting_banner on Press, actual=$bannerGap dp",
            bannerGap >= 5f,
        )
        val filterGap = summaryBounds.top.value - inputBounds.bottom.value
        assertTrue(
            "Expected explicit separation (>= 5dp) below grid_search_filter_controls on Press, actual=$filterGap dp",
            filterGap >= 5f,
        )
        val cardGap = card1.top.value - card0.bottom.value
        assertTrue(
            "Expected 0dp gap between SearchResultCard rows on Press, actual=$cardGap dp",
            abs(cardGap) <= 1f,
        )
    }

    @Test
    fun altMonitorInboxFeedStacksCardsFlushOnPress() {
        val ariaProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Aria.Trader",
            startLocation = "last",
        )
        val alts = listOf(
            CompanionAltState(
                accountScope = ariaProfile.normalizedIdentity(),
                profile = ariaProfile,
                gridLabel = Grid.AGNI.label,
                connectionState = ConnectionState.CONNECTED,
                unreadCount = 2,
                items = listOf(
                    CompanionInboxItem.Payment(
                        notice = PaymentNotice(
                            id = 501L,
                            direction = PaymentDirection.INCOMING,
                            status = PaymentStatus.RECEIVED,
                            targetId = UUID.randomUUID(),
                            targetName = "Marcus.Vane",
                            isResident = true,
                            amount = 500,
                            description = "First purchase",
                            timestampMs = 1_700_000_002_000L,
                        ),
                    ),
                    CompanionInboxItem.Payment(
                        notice = PaymentNotice(
                            id = 502L,
                            direction = PaymentDirection.INCOMING,
                            status = PaymentStatus.RECEIVED,
                            targetId = UUID.randomUUID(),
                            targetName = "Elena.Vance",
                            isResident = true,
                            amount = 750,
                            description = "Second purchase",
                            timestampMs = 1_700_000_001_000L,
                        ),
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                AltMonitorSheetContent(
                    alts = alts,
                    selectedAccountScope = alts.first().accountScope,
                    onSelectAlt = {},
                    onManageAlts = {},
                    onClose = {},
                    onPromoteTo3d = {},
                    onDisconnect = {},
                    onAcceptOffer = { _, _ -> true },
                    onDeclineOffer = { _, _ -> true },
                    onSelectReplyPeer = { _, _, _ -> },
                    onSendReply = { _, _, _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val cardA = composeRule.onNodeWithTag("alt_monitor_payment_501").assertIsDisplayed().getUnclippedBoundsInRoot()
        val cardB = composeRule.onNodeWithTag("alt_monitor_payment_502").assertIsDisplayed().getUnclippedBoundsInRoot()
        val gap = cardB.top.value - cardA.bottom.value
        assertTrue("Expected 0dp gap between alt monitor inbox cards on Press, actual=$gap dp", abs(gap) <= 1f)
    }

    @Test
    fun inspectAttachmentsListStacksCardsFlushOnPress() {
        val items = listOf(
            InspectedAttachmentItem(
                localId = 101L,
                fullId = UUID.fromString("00000000-0000-4000-8000-000000000101"),
                attachmentPoint = 2,
                attachmentPointLabel = "Skull",
                score = 12_400,
                triangleEstimate = 4_200,
                isMesh = true,
                displayName = "Sculpted Hair",
                description = "",
                creatorId = null,
                ownerId = null,
                creatorName = "Atelier",
                ownerName = null,
                propertiesLoaded = true,
                isDerendered = false,
            ),
            InspectedAttachmentItem(
                localId = 102L,
                fullId = UUID.fromString("00000000-0000-4000-8000-000000000102"),
                attachmentPoint = 9,
                attachmentPointLabel = "Spine",
                score = 8_100,
                triangleEstimate = 2_800,
                isMesh = true,
                displayName = "Tailored Coat",
                description = "",
                creatorId = null,
                ownerId = null,
                creatorName = "Atelier",
                ownerName = null,
                propertiesLoaded = true,
                isDerendered = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                InspectAvatarAttachmentsSheetContent(
                    avatarDisplayName = "Elena Vance",
                    totalArc = 20_500,
                    totalAttachmentCount = 2,
                    severity = AvatarComplexitySeverity.LOW,
                    isConnected = true,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    sortMode = InspectAttachmentSortMode.COMPLEXITY,
                    onSelectSortMode = {},
                    items = items,
                    hasAnyAttachments = true,
                    expandedLocalId = null,
                    onToggleExpand = {},
                    onOpenProfile = { _, _ -> },
                    onDerenderTemp = {},
                    onRequestBlacklist = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val cardA = composeRule.onNodeWithTag("inspect_attachment_card_101").assertIsDisplayed().getUnclippedBoundsInRoot()
        val cardB = composeRule.onNodeWithTag("inspect_attachment_card_102").assertIsDisplayed().getUnclippedBoundsInRoot()
        val gap = cardB.top.value - cardA.bottom.value
        assertTrue("Expected 0dp gap between inspect attachment cards on Press, actual=$gap dp", abs(gap) <= 1f)
    }

    @Test
    fun pressSearchResultCardResolvesDefaultCardHairlineRuleAndKeepsInlineLoadingState() {
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, scheme, extra)

        assertEquals(6.dp, LookResolver.listSpacingFor(LayoutPacks.PRESS))
        assertEquals(0.dp, LookResolver.cardStackSpacingFor(LayoutPacks.PRESS))
        assertEquals(0.dp, LookResolver.cardStackSpacingFor(LayoutPacks.RULE_RAIL))

        val ruleStyle = resolveThemedSurfaceRuleStyle(
            look = pressLook,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = null,
            containerColor = pressLook.cardSurface,
            colorScheme = scheme,
        )
        assertTrue(
            "Expected Press CARD rule style to have active bottom hairline rule, actual=${ruleStyle.bottomRuleWidth}",
            ruleStyle.bottomRuleWidth > 0.dp,
        )
        assertNotEquals(
            "Expected Press CARD hairline rule color to be visible",
            Color.Transparent,
            ruleStyle.ruleColor,
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.PRESS) {
                SearchResultCard(
                    title = "Caledon Oxbridge University",
                    subtitle = "Traffic: 4,820",
                    actionLabel = "Inspect",
                    onAction = {},
                    isLoading = true,
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_result_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_result_loading").assertIsDisplayed()
    }
}

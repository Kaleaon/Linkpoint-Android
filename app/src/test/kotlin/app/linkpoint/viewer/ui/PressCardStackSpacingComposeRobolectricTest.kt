package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.AgentExperiencesState
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupAccountingState
import app.linkpoint.core.model.GroupAccountingSubView
import app.linkpoint.core.model.GroupContributionResult
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNoticeDigestRefreshState
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.LandHoldingsState
import app.linkpoint.core.model.LandStatEntry
import app.linkpoint.core.model.LandStatReportState
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.LandTierSummary
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.StarterAvatarCategory
import app.linkpoint.core.model.StarterOutfitEntry
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.DanceDeckState
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeConnectionState
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SyncedGroupDanceState
import app.linkpoint.viewer.CompanionAltState
import app.linkpoint.viewer.CompanionInboxItem
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.RegionTrackerUiState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.BeatClockSnapshot
import app.linkpoint.viewer.data.OfflineInventoryItem
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedContentColumn
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import kotlinx.coroutines.Dispatchers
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    @Test
    fun experiencesScreenStacksFlushOnPressAndPreservesListSpacingOnDefault() {
        val host = createHost("press_experiences_spacing_test")
        val expA = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val expB = UUID.fromString("00000000-0000-4000-8000-000000000202")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_agentExperiences",
            AgentExperiencesState(
                allowedIds = listOf(expA, expB),
                summaries = mapOf(
                    expA to ExperienceSummary(experienceId = expA, name = "Aether Transit", ownerName = "Linden Lab"),
                    expB to ExperienceSummary(experienceId = expB, name = "Clockwork Arcade", ownerName = "Atelier"),
                ),
                loaded = true,
                capabilitiesAvailable = true,
                canManage = true,
            ),
        )

        var activePack by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ExperiencesScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val pressCardA = composeRule.onNodeWithTag("experience_row_$expA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressCardB = composeRule.onNodeWithTag("experience_row_$expB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressInspectA = composeRule.onNodeWithTag("experience_inspect_$expA", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressGap = pressCardB.top.value - pressCardA.bottom.value
        assertTrue("Expected 0dp gap between experience cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)
        assertTrue(
            "Expected experience card content flush on Press, cardLeft=${pressCardA.left.value} contentLeft=${pressInspectA.left.value}",
            abs(pressInspectA.left.value - pressCardA.left.value) <= 1f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.ALL.first() }
        composeRule.waitForIdle()

        val defaultCardA = composeRule.onNodeWithTag("experience_row_$expA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultCardB = composeRule.onNodeWithTag("experience_row_$expB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultCardB.top.value - defaultCardA.bottom.value
        assertTrue("Expected non-zero listSpacing gap on default layout pack, actual=$defaultGap dp", defaultGap >= 5f)
    }

    @Test
    fun groupsNoticesDigestStacksFlushOnPressWithHeaderSeparation() {
        val host = createHost("press_groups_digest_spacing_test")
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000000301")
        val noticeA = UUID.fromString("00000000-0000-4000-8000-000000000311")
        val noticeB = UUID.fromString("00000000-0000-4000-8000-000000000312")
        val groups = listOf(GroupInfo(id = groupId, name = "Builders Guild", acceptNotices = true))
        val notices = listOf(
            GroupNoticeDigestItem(
                noticeId = noticeA,
                groupId = groupId,
                groupName = "Builders Guild",
                subject = "Workshop Schedule",
                fromName = "Alice Vance",
                timestampMs = 1_700_000_200_000L,
                hasAttachment = false,
            ),
            GroupNoticeDigestItem(
                noticeId = noticeB,
                groupId = groupId,
                groupName = "Builders Guild",
                subject = "Texture Pack Update",
                fromName = "Bram Novak",
                timestampMs = 1_700_000_100_000L,
                hasAttachment = false,
            ),
        )

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                GroupsNoticesDigestSubView(
                    host = host,
                    groups = groups,
                    mergedNotices = notices,
                    refreshState = GroupNoticeDigestRefreshState(),
                    cachedLastRefreshedAtMs = null,
                    isConnected = true,
                    disconnectedMsg = "Disconnected",
                    uiScope = scope,
                )
            }
        }
        composeRule.waitForIdle()

        val cardA = composeRule.onNodeWithTag("groups_digest_row_$noticeA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val cardB = composeRule.onNodeWithTag("groups_digest_row_$noticeB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val gap = cardB.top.value - cardA.bottom.value
        assertTrue("Expected 0dp gap between group notice digest cards on Press, actual=$gap dp", abs(gap) <= 1f)

        val searchField = composeRule.onNodeWithTag("groups_digest_search_input").assertIsDisplayed().getUnclippedBoundsInRoot()
        val headerToCardGap = cardA.top.value - searchField.bottom.value
        assertTrue(
            "Expected preserved separation between digest controls and first notice card on Press, actual=$headerToCardGap dp",
            headerToCardGap >= 5f,
        )
    }

    @Test
    fun gesturesScreenStacksFlushOnPressAndPreservesNonPressSpacing() {
        val gestureA = UUID.fromString("00000000-0000-4000-8000-000000000401")
        val gestureB = UUID.fromString("00000000-0000-4000-8000-000000000402")
        val activeGestures = listOf(
            ActiveGesture(itemId = gestureA, assetId = UUID.fromString("00000000-0000-4000-8000-000000000411"), name = "Bow", loaded = true),
            ActiveGesture(itemId = gestureB, assetId = UUID.fromString("00000000-0000-4000-8000-000000000412"), name = "Wave", loaded = true),
        )

        var activePack by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                GesturesScreenContent(
                    activeGestures = activeGestures,
                    inventoryGestures = emptyList(),
                    filterDispatcher = Dispatchers.Unconfined,
                )
            }
        }
        composeRule.waitForIdle()

        val listBoundsPress = composeRule.onNodeWithTag("gestures_list").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressRowA = composeRule.onNodeWithTag("gesture_active_row_$gestureA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("gesture_active_row_$gestureB").assertIsDisplayed()
        assertTrue(
            "Expected flush left edge for gesture row content on Press, listLeft=${listBoundsPress.left.value} rowLeft=${pressRowA.left.value}",
            abs(pressRowA.left.value - listBoundsPress.left.value) <= 1f,
        )
        val pressCardA = composeRule.onNodeWithTag("gesture_active_card_$gestureA", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val pressCardB = composeRule.onNodeWithTag("gesture_active_card_$gestureB", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val pressGap = pressCardB.top.value - pressCardA.bottom.value
        assertTrue("Expected zero Press gesture card gap, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultCardA = composeRule.onNodeWithTag("gesture_active_card_$gestureA", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val defaultCardB = composeRule.onNodeWithTag("gesture_active_card_$gestureB", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val defaultGap = defaultCardB.top.value - defaultCardA.bottom.value
        val expected = LookResolver.densityTokensFor(LayoutPacks.DEFAULT).compactSpacing.value
        assertTrue("Expected original compact gesture card gap of $expected dp, actual=$defaultGap dp", abs(defaultGap - expected) <= 1f)
    }

    @Test
    fun outfitsStartersListModeStacksFlushOnPressAndPreservesGridGap() {
        val host = createHost("press_outfits_starters_spacing_test")
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000500")
        val starterA = UUID.fromString("00000000-0000-4000-8000-000000000501")
        val starterB = UUID.fromString("00000000-0000-4000-8000-000000000502")
        val snapshot = OutfitsInventorySnapshot(
            starterOutfitsRootId = rootId,
            starterOutfitFolders = listOf(
                StarterOutfitEntry(
                    folder = InventoryFolder(id = starterA, parentId = rootId, name = "Avery", typeDefault = -1, version = 1),
                    category = StarterAvatarCategory.MESH,
                    categoryLabel = "Mesh",
                ),
                StarterOutfitEntry(
                    folder = InventoryFolder(id = starterB, parentId = rootId, name = "Blake", typeDefault = -1, version = 1),
                    category = StarterAvatarCategory.CLASSIC,
                    categoryLabel = "Classic",
                ),
            ),
            loadedStarterFolderIds = setOf(starterA, starterB),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                OutfitsStartersSubView(
                    host = host,
                    outfitsSnapshot = snapshot,
                    isConnected = true,
                    isOutfitMutationBusy = false,
                    busyOutfitId = null,
                    status = null,
                    onStatus = {},
                    onWearStarter = {},
                    fetchInventoryFolders = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Switch from default grid mode to 1-column list mode.
        val _ = composeRule.onNodeWithTag("starters_view_mode_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val listCardA = composeRule.onNodeWithTag("starter_card_$starterA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val listCardB = composeRule.onNodeWithTag("starter_card_$starterB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val listGap = listCardB.top.value - listCardA.bottom.value
        assertTrue("Expected 0dp gap between starter cards in Press list mode, actual=$listGap dp", abs(listGap) <= 1f)

        // Toggle back to grid mode and verify grid spacing is preserved.
        val _ = composeRule.onNodeWithTag("starters_view_mode_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val gridCardA = composeRule.onNodeWithTag("starter_card_$starterA").assertIsDisplayed().getUnclippedBoundsInRoot()
        val gridCardB = composeRule.onNodeWithTag("starter_card_$starterB").assertIsDisplayed().getUnclippedBoundsInRoot()
        val gridSpacing = if (abs(gridCardB.top.value - gridCardA.top.value) <= 2f) {
            gridCardB.left.value - gridCardA.right.value
        } else {
            gridCardB.top.value - gridCardA.bottom.value
        }
        assertTrue("Expected preserved grid spacing in Press grid mode, actual=$gridSpacing dp", gridSpacing >= 5f)
    }

    @Test
    fun profileScreenStacksCardsFlushOnPressAndPreservesListSpacingOnDefault() {
        val host = createHost("press_profile_spacing_test")
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000601")
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(
                    id = UUID.fromString("00000000-0000-4000-8000-000000000602"),
                    name = "Press Editorial Guild",
                    acceptNotices = true,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        var activePack by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ProfileScreen(
                    host = host,
                    selfIdOverride = selfId,
                    loadProfile = {
                        AvatarProfile(
                            id = selfId,
                            about = "Editorial reader profile.",
                            bornOn = "04/12/2018",
                            partnerId = null,
                            profileUrl = "",
                            flags = 0L,
                        )
                    },
                    loadPicks = { emptyList() },
                    onCopyToClipboard = { _, _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val pressBioCard = composeRule.onNodeWithTag("profile_card_2nd_life").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGroupsCard = composeRule.onNodeWithTag("profile_card_groups").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressRezzedCard = composeRule.onNodeWithTag("profile_card_rezzed").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap1 = pressGroupsCard.top.value - pressBioCard.bottom.value
        val pressGap2 = pressRezzedCard.top.value - pressGroupsCard.bottom.value
        assertTrue("Expected 0dp gap between profile bio and groups cards on Press, actual=$pressGap1 dp", abs(pressGap1) <= 1f)
        assertTrue("Expected 0dp gap between profile groups and rezzed cards on Press, actual=$pressGap2 dp", abs(pressGap2) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultBioCard = composeRule.onNodeWithTag("profile_card_2nd_life").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGroupsCard = composeRule.onNodeWithTag("profile_card_groups").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultGroupsCard.top.value - defaultBioCard.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press profile cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun chatDetailInspectorStacksCardsFlushOnPressAndPreservesListSpacingOnDefault() {
        val host = createHost("press_chat_inspector_spacing_test")
        val selectionState = NonWorldSplitSelectionState()
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ChatDetailInspector(
                    host = host,
                    selectionState = selectionState,
                )
            }
        }
        composeRule.waitForIdle()

        val pressSummary = composeRule.onNodeWithTag("detail_chat_summary_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressContext = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressContext.top.value - pressSummary.bottom.value
        assertTrue("Expected 0dp gap between chat inspector cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultSummary = composeRule.onNodeWithTag("detail_chat_summary_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultContext = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultContext.top.value - defaultSummary.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press chat inspector cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun profileSelectableEntryListStacksFlushOnPressAndPreservesListSpacingOnDefault() {
        val entries = listOf("pick_a" to "Caledon Oxbridge", "pick_b" to "Ahern Plaza")
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ProfileSelectableEntryList(
                    state = AsyncLoadState.Loaded(entries),
                    loadingLabel = "Loading",
                    emptyMessage = "Empty",
                    errorMessage = "Error",
                    testTagPrefix = "profile_picks",
                    isOwnProfile = false,
                    deleteContentDescription = "Delete",
                    isSelected = { false },
                    itemLabel = { it.second },
                    itemTestTag = { "profile_pick_${it.first}" },
                    deleteTestTag = { "profile_pick_delete_${it.first}" },
                    onRetry = {},
                    onSelect = {},
                    onDelete = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressCardA = composeRule.onNodeWithTag("profile_pick_pick_a").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressCardB = composeRule.onNodeWithTag("profile_pick_pick_b").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressCardB.top.value - pressCardA.bottom.value
        assertTrue("Expected 0dp gap between profile summary cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultCardA = composeRule.onNodeWithTag("profile_pick_pick_a").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultCardB = composeRule.onNodeWithTag("profile_pick_pick_b").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultCardB.top.value - defaultCardA.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press profile summary cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun transactionsInsightsSectionStacksCardsFlushOnPressAndPreservesRowGap() {
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                TransactionsInsightsSection(
                    expanded = true,
                    onToggleExpanded = {},
                    todayInflow = 1200,
                    sevenDayInflow = 4500,
                    thirtyDayInflow = 9800,
                    todayOutflow = 400,
                    sevenDayOutflow = 1500,
                    thirtyDayOutflow = 3200,
                    dailyCapLinden = 1000,
                    topPayers = listOf(TopPayerTotal(name = "Alice Vance", totalInflow = 1200, count = 2)),
                    topRecipients = listOf(TopRecipientTotal(name = "Bob Sterling", totalOutflow = 400, count = 1)),
                    hasNotices = true,
                    compactCardPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    onOpenGuardrails = {},
                    onRequestClearHistory = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressToday = composeRule.onNodeWithTag("transactions_today_net_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressSevenDay = composeRule.onNodeWithTag("transactions_7d_net_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressBudget = composeRule.onNodeWithTag("transactions_daily_budget_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressPayers = composeRule.onNodeWithTag("transactions_top_payers_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressRecipients = composeRule.onNodeWithTag("transactions_top_recipients_card").assertIsDisplayed().getUnclippedBoundsInRoot()

        val pressHorizontalGap = pressSevenDay.left.value - pressToday.right.value
        assertTrue(
            "Expected horizontal Row gap between metric cards to remain positive on Press, actual=$pressHorizontalGap dp",
            pressHorizontalGap >= 5f,
        )
        val pressGap1 = pressPayers.top.value - pressBudget.bottom.value
        val pressGap2 = pressRecipients.top.value - pressPayers.bottom.value
        assertTrue("Expected 0dp gap between budget and top payers cards on Press, actual=$pressGap1 dp", abs(pressGap1) <= 1f)
        assertTrue("Expected 0dp gap between top payers and top recipients cards on Press, actual=$pressGap2 dp", abs(pressGap2) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultBudget = composeRule.onNodeWithTag("transactions_daily_budget_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultPayers = composeRule.onNodeWithTag("transactions_top_payers_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultPayers.top.value - defaultBudget.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press insights cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun griefGuardQuarantineTrayStacksIncidentsFlushOnPressAndPreservesListSpacingOnDefault() {
        val incidents = listOf(
            GriefGuardIncident(
                id = 1L,
                targetId = UUID.fromString("00000000-0000-4000-8000-000000000701"),
                targetType = AssetBlacklistType.OBJECT,
                objectName = "Particle Emitter A",
                reason = GriefGuardAnomalyKind.PARTICLE_FLOOD,
                detail = GriefGuardIncidentDetail.ParticleFlood(spriteCount = 4200),
                timestampMs = 1_700_000_002_000L,
                regionName = "Ahern",
            ),
            GriefGuardIncident(
                id = 2L,
                targetId = UUID.fromString("00000000-0000-4000-8000-000000000702"),
                targetType = AssetBlacklistType.OBJECT,
                objectName = "Particle Emitter B",
                reason = GriefGuardAnomalyKind.PARTICLE_FLOOD,
                detail = GriefGuardIncidentDetail.ParticleFlood(spriteCount = 3100),
                timestampMs = 1_700_000_001_000L,
                regionName = "Ahern",
            ),
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                GriefGuardQuarantineTraySheet(
                    panicShield = GriefPanicShieldState(active = false),
                    griefGuardState = GriefGuardState(incidents = incidents),
                    onSetPanicShieldActive = {},
                    onRestoreIncident = {},
                    onPromotePermanent = {},
                    onReportAbuse = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressCard1 = composeRule.onNodeWithTag("grief_guard_incident_card_1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressCard2 = composeRule.onNodeWithTag("grief_guard_incident_card_2").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressCard2.top.value - pressCard1.bottom.value
        assertTrue("Expected 0dp gap between Grief Guard incident cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultCard1 = composeRule.onNodeWithTag("grief_guard_incident_card_1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultCard2 = composeRule.onNodeWithTag("grief_guard_incident_card_2").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultCard2.top.value - defaultCard1.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press Grief Guard incident cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun lslBridgeControlsRenderFlushMarginsOnPressAndSingleCardPaddingOnDefault() {
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        val config = LslBridgeConfig(enabled = true)
        val status = LslBridgeStatusSnapshot(
            enabled = true,
            connectionState = LslBridgeConnectionState.CONNECTED,
            bridgeChannel = -123456,
            bridgeObjectName = "Linkpoint Bridge",
            bridgeVersion = "1.0",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                LslBridgeControlsContent(
                    config = config,
                    status = status,
                    rlvaCanFly = true,
                    showEnableToggle = true,
                    onSetEnabled = {},
                    onSetFlightAssist = {},
                    onSetMoveLock = {},
                    onSetMoveLockAutoRelease = {},
                    onReconnect = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressStatusCard = composeRule.onNodeWithTag("lsl_bridge_status_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressStatusText = composeRule.onNodeWithTag("lsl_bridge_status_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressStartInset = pressStatusText.left.value - pressStatusCard.left.value
        assertTrue(
            "Expected flush 0dp start margin inside lsl_bridge_status_card on Press, actual=$pressStartInset dp",
            abs(pressStartInset) <= 1f,
        )

        val pressToggle = composeRule.onNodeWithTag("lsl_bridge_enable_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
        val toggleToCardGap = pressStatusCard.top.value - pressToggle.bottom.value
        assertTrue(
            "Expected preserved separation between enable toggle and status card on Press, actual=$toggleToCardGap dp",
            toggleToCardGap >= 5f,
        )

        val _ = composeRule.onNodeWithTag("lsl_bridge_setup_guide_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val pressGuideCard = composeRule.onNodeWithTag("lsl_bridge_setup_guide_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressCopyBtn = composeRule.onNodeWithTag("lsl_bridge_copy_script_button", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressGuideStartInset = pressCopyBtn.left.value - pressGuideCard.left.value
        assertTrue(
            "Expected flush 0dp start margin inside lsl_bridge_setup_guide_card on Press, actual=$pressGuideStartInset dp",
            abs(pressGuideStartInset) <= 1f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultStatusCard = composeRule.onNodeWithTag("lsl_bridge_status_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultStatusText = composeRule.onNodeWithTag("lsl_bridge_status_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val defaultStartInset = defaultStatusText.left.value - defaultStatusCard.left.value
        val singlePadding = LookResolver.densityTokensFor(LayoutPacks.DEFAULT).cardPadding.value
        assertTrue(
            "Expected single card padding (~$singlePadding dp, not doubled) inside lsl_bridge_status_card on Default, actual=$defaultStartInset dp",
            defaultStartInset in (singlePadding - 2f)..(singlePadding + 4f),
        )
    }

    @Test
    fun parcelVenueProfileCardsRenderFlushMarginsOnPressAndSingleCardPaddingOnDefault() {
        val host = createHost("press_venue_profile_margins_test")
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ParcelVenueProfileSheet(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressSummaryCard = composeRule.onNodeWithTag("venue_profile_summary_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGraphicsValue = composeRule.onNodeWithTag("venue_profile_value_graphics", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressEndInset = pressSummaryCard.right.value - pressGraphicsValue.right.value
        assertTrue(
            "Expected flush 0dp end margin inside venue_profile_summary_card on Press, actual=$pressEndInset dp",
            abs(pressEndInset) <= 1f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultSummaryCard = composeRule.onNodeWithTag("venue_profile_summary_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGraphicsValue = composeRule.onNodeWithTag("venue_profile_value_graphics", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val defaultEndInset = defaultSummaryCard.right.value - defaultGraphicsValue.right.value
        val singlePadding = LookResolver.densityTokensFor(LayoutPacks.DEFAULT).cardPadding.value
        assertTrue(
            "Expected single card padding (~$singlePadding dp, not doubled) inside venue_profile_summary_card on Default, actual=$defaultEndInset dp",
            defaultEndInset in (singlePadding - 2f)..(singlePadding + 4f),
        )
    }

    @Test
    fun parcelVenueQuickPrefsCardRendersFlushMarginsOnPressAndSingleCardPaddingOnDefault() {
        val host = createHost("press_venue_quick_prefs_margins_test")
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ParcelVenueQuickPrefsCard(host = host)
            }
        }
        composeRule.waitForIdle()

        val pressCard = composeRule.onNodeWithTag("quick_prefs_venue_profile_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressStatus = composeRule.onNodeWithTag("quick_prefs_venue_profile_status", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressEndInset = pressCard.right.value - pressStatus.right.value
        assertTrue(
            "Expected flush 0dp end margin inside quick_prefs_venue_profile_card on Press, actual=$pressEndInset dp",
            abs(pressEndInset) <= 1f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultCard = composeRule.onNodeWithTag("quick_prefs_venue_profile_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultStatus = composeRule.onNodeWithTag("quick_prefs_venue_profile_status", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val defaultEndInset = defaultCard.right.value - defaultStatus.right.value
        val singlePadding = LookResolver.densityTokensFor(LayoutPacks.DEFAULT).cardPadding.value
        assertTrue(
            "Expected single card padding (~$singlePadding dp, not doubled) inside quick_prefs_venue_profile_card on Default, actual=$defaultEndInset dp",
            defaultEndInset in (singlePadding - 2f)..(singlePadding + 4f),
        )
    }

    private fun extractNodeBackgroundColors(layoutInfo: LayoutInfo): List<Color> = layoutInfo.getModifierInfo().mapNotNull { info ->
        val modifier = info.modifier
        if (modifier.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
        val colorField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
            .firstOrNull()
        colorField?.let { field ->
            field.isAccessible = true
            when (val raw = field.get(modifier)) {
                is Color -> raw
                is Long -> Color(raw.toULong())
                else -> null
            }
        }
    }

    private fun findNearestAncestorWithBackground(layoutInfo: LayoutInfo): LayoutInfo? = generateSequence(layoutInfo.parentInfo) { it.parentInfo }
        .firstOrNull { extractNodeBackgroundColors(it).isNotEmpty() }

    private fun hasDirectChildDrawWithContent(layoutInfo: LayoutInfo): Boolean {
        val children = runCatching {
            val method = layoutInfo.javaClass.getMethod("getChildren\$ui_release")
            @Suppress("UNCHECKED_CAST")
            method.invoke(layoutInfo) as? List<LayoutInfo>
        }.getOrNull() ?: runCatching {
            val method = layoutInfo.javaClass.getMethod("getChildren")
            @Suppress("UNCHECKED_CAST")
            method.invoke(layoutInfo) as? List<LayoutInfo>
        }.getOrNull().orEmpty()
        return children.any { child ->
            child.getModifierInfo().any { info ->
                info.modifier.javaClass.simpleName.contains("DrawWithContent")
            }
        }
    }

    private fun buildAttachmentSnapshot(): AttachmentOccupancySnapshot {
        val hudItem = OccupiedAttachmentEntry(
            itemId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            name = "Press Radar HUD",
        )
        val headItem = OccupiedAttachmentEntry(
            itemId = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            name = "Editorial Beret",
        )
        val unknownItem = OccupiedAttachmentEntry(
            itemId = UUID.fromString("40000000-0000-4000-8000-000000000003"),
            name = "Legacy Attachment",
        )
        val entriesByPoint = mapOf(
            AttachmentPoint.HUD_TOP_RIGHT to listOf(hudItem),
            2 to listOf(headItem),
        )
        val slots = AttachmentPoint.ALL.map { pt ->
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = pt.name,
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = entriesByPoint[pt.id].orEmpty(),
            )
        }
        return AttachmentOccupancySnapshot(
            totalWorn = 3,
            maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            slots = slots,
            unknownPointItems = listOf(unknownItem),
        )
    }

    @Test
    fun attachmentOccupancySectionCardsUsePressTransparentFillsHairlineRulesAndZeroGapStack() {
        val snapshot = buildAttachmentSnapshot()
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        var highContrast by mutableStateOf(false)
        var wornCount by mutableIntStateOf(12)
        var capturedCs: ColorScheme? = null
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                capturedCs = MaterialTheme.colorScheme
                capturedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AttachmentBudgetMeter(wornCount = wornCount)
                    AttachmentSlotsOccupancySection(
                        snapshot = snapshot,
                        canMutate = true,
                        onMoveItemToFreeSlot = {},
                        onDetachItem = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val pressCs = requireNotNull(capturedCs)
        val pressLook = requireNotNull(capturedLook)
        assertEquals(1.dp, pressLook.cardBottomRuleWidth)
        assertEquals(Color.Transparent, pressLook.cardSurface)

        val sectionTags = listOf("hud_anchor_grid") +
            AttachmentBodyRegion.BODY_REGIONS.map { "slot_region_card_${it.name.lowercase()}" } +
            listOf("slot_region_card_other")
        val allCardTags = listOf("outfits_attachment_budget_meter") + sectionTags

        for (tag in allCardTags) {
            val layoutInfo = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val bgColors = extractNodeBackgroundColors(layoutInfo)
            assertTrue(
                "Expected $tag to resolve Color.Transparent container under Press (CARD role), got $bgColors",
                bgColors.isNotEmpty() && bgColors.all { it == Color.Transparent },
            )
            assertTrue(
                "Expected $tag to draw Press bottom hairline rule decoration",
                hasDirectChildDrawWithContent(layoutInfo),
            )
        }

        // Verify AttachmentBudgetMeter warning and full states route semantic accent tint into Press rule style.
        val warningRuleStyle = resolveThemedSurfaceRuleStyle(
            look = pressLook,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = pressCs.tertiary,
            containerColor = pressLook.cardSurface,
            colorScheme = pressCs,
        )
        val fullRuleStyle = resolveThemedSurfaceRuleStyle(
            look = pressLook,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = pressCs.error,
            containerColor = pressLook.cardSurface,
            colorScheme = pressCs,
        )
        assertEquals(1.dp, warningRuleStyle.bottomRuleWidth)
        assertEquals(1.dp, fullRuleStyle.bottomRuleWidth)
        assertNotEquals(Color.Transparent, warningRuleStyle.ruleColor)
        assertNotEquals(Color.Transparent, fullRuleStyle.ruleColor)
        composeRule.runOnIdle { wornCount = AttachmentOccupancySnapshot.WARNING_THRESHOLD }
        composeRule.waitForIdle()
        assertTrue(
            "Expected warning AttachmentBudgetMeter to keep transparent Press fill",
            extractNodeBackgroundColors(
                composeRule.onNodeWithTag("outfits_attachment_budget_meter").fetchSemanticsNode().layoutInfo,
            ).all { it == Color.Transparent },
        )
        composeRule.runOnIdle { wornCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS }
        composeRule.waitForIdle()
        assertTrue(
            "Expected full AttachmentBudgetMeter to keep transparent Press fill",
            extractNodeBackgroundColors(
                composeRule.onNodeWithTag("outfits_attachment_budget_meter").fetchSemanticsNode().layoutInfo,
            ).all { it == Color.Transparent },
        )

        // All 7 AttachmentSlotsOccupancySection cards/accordions stack with 0.dp gap under Press.
        val stackSectionTags = listOf("hud_anchor_grid") +
            AttachmentBodyRegion.BODY_REGIONS.map { "slot_region_section_${it.name.lowercase()}" } +
            listOf("slot_region_card_other")
        val pressBounds = stackSectionTags.map { tag ->
            tag to composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        }
        for (index in 0 until pressBounds.lastIndex) {
            val (prevTag, prevRect) = pressBounds[index]
            val (nextTag, nextRect) = pressBounds[index + 1]
            val gap = nextRect.top.value - prevRect.bottom.value
            assertTrue(
                "Expected 0dp Press stack gap between $prevTag and $nextTag, actual=$gap dp",
                abs(gap) <= 1f,
            )
        }

        // High Contrast Press resolves opaque colorScheme.surface and >= 2.dp hairline rules.
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        val hcCs = requireNotNull(capturedCs)
        val hcLook = requireNotNull(capturedLook)
        assertTrue(
            "Expected High Contrast Press bottom rule >= 2.dp, actual=${hcLook.cardBottomRuleWidth}",
            hcLook.cardBottomRuleWidth >= 2.dp,
        )
        for (tag in allCardTags) {
            val layoutInfo = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val bgColors = extractNodeBackgroundColors(layoutInfo)
            assertTrue(
                "Expected $tag to resolve opaque surface in High Contrast Press, got $bgColors",
                bgColors.isNotEmpty() && bgColors.all { it == hcCs.surface.copy(alpha = 1f) },
            )
            assertTrue(
                "Expected $tag to draw >= 2.dp hairline rule in High Contrast Press",
                hasDirectChildDrawWithContent(layoutInfo),
            )
        }

        // Non-Press layout pack retains density listSpacing between stacked section cards.
        composeRule.runOnIdle {
            highContrast = false
            activePack = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        val defaultHud = composeRule.onNodeWithTag("hud_anchor_grid").getUnclippedBoundsInRoot()
        val defaultHead = composeRule.onNodeWithTag("slot_region_card_head").getUnclippedBoundsInRoot()
        val defaultGap = defaultHead.top.value - defaultHud.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press AttachmentSlotsOccupancySection to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun appearanceDisplayTogglesUsePressTransparentFillsHairlineRulesAndZeroGapBelowPreview() {
        val host = createHost("press_appearance_display_toggles_test")
        host.setPalette(Palettes.ALL.first().key)
        host.setLayout(LayoutPacks.PRESS.key)
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        var highContrast by mutableStateOf(false)
        var capturedCs: ColorScheme? = null
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                capturedCs = MaterialTheme.colorScheme
                capturedLook = LocalLinkpointLook.current
                AppearanceBottomSheet(host = host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val pressLook = requireNotNull(capturedLook)
        assertEquals(1.dp, pressLook.cardBottomRuleWidth)

        val toggleTags = listOf(
            "appearance_compact_density_switch",
            "appearance_large_type_switch",
            "appearance_desktop_floaters_switch",
            "appearance_reduce_motion_switch",
        )

        for (tag in toggleTags) {
            val switchNode = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            val surfaceLayoutInfo = requireNotNull(findNearestAncestorWithBackground(switchNode.layoutInfo)) {
                "Expected ancestor ThemedSurface with background for $tag"
            }
            val bgColors = extractNodeBackgroundColors(surfaceLayoutInfo)
            assertTrue(
                "Expected $tag card to resolve Color.Transparent under Press (CARD role), got $bgColors",
                bgColors.isNotEmpty() && bgColors.all { it == Color.Transparent },
            )
            assertTrue(
                "Expected $tag card to draw Press bottom hairline rule decoration",
                hasDirectChildDrawWithContent(surfaceLayoutInfo),
            )
        }

        // LiveDesignPreviewCard keeps listSpacing above the toggle stack, while the four toggles stack at 0.dp.
        val previewFooterBounds = composeRule.onNodeWithTag("appearance_v3_profile_summary").getUnclippedBoundsInRoot()
        val pressToggleBounds = toggleTags.map { tag ->
            tag to composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        }
        val previewToFirstToggleGap = pressToggleBounds.first().second.top.value - previewFooterBounds.bottom.value
        val expectedPressListSpacing = LookResolver.listSpacingFor(LayoutPacks.PRESS).value
        assertTrue(
            "Expected LiveDesignPreviewCard to keep ~$expectedPressListSpacing dp listSpacing above toggle stack on Press, actual=$previewToFirstToggleGap dp",
            abs(previewToFirstToggleGap - expectedPressListSpacing) <= 1.5f,
        )
        for (index in 0 until pressToggleBounds.lastIndex) {
            val (prevTag, prevRect) = pressToggleBounds[index]
            val (nextTag, nextRect) = pressToggleBounds[index + 1]
            val gap = nextRect.top.value - prevRect.bottom.value
            assertTrue(
                "Expected 0dp Press stack gap between $prevTag and $nextTag, actual=$gap dp",
                abs(gap) <= 1f,
            )
        }

        // High Contrast Press resolves opaque colorScheme.surface and >= 2.dp hairline rules.
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        val hcCs = requireNotNull(capturedCs)
        val hcLook = requireNotNull(capturedLook)
        assertEquals(hcCs.surface.copy(alpha = 1f), hcLook.cardSurface)
        assertTrue(
            "Expected High Contrast Press bottom rule >= 2.dp, actual=${hcLook.cardBottomRuleWidth}",
            hcLook.cardBottomRuleWidth >= 2.dp,
        )
        for (tag in toggleTags) {
            val switchNode = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            val surfaceLayoutInfo = requireNotNull(findNearestAncestorWithBackground(switchNode.layoutInfo)) {
                "Expected ancestor ThemedSurface with background for $tag in High Contrast Press"
            }
            val bgColors = extractNodeBackgroundColors(surfaceLayoutInfo)
            assertTrue(
                "Expected $tag card to resolve opaque surface in High Contrast Press, got $bgColors",
                bgColors.isNotEmpty() && bgColors.all { it.alpha == 1f },
            )
            assertTrue(
                "Expected $tag card to draw >= 2.dp hairline rule in High Contrast Press",
                hasDirectChildDrawWithContent(surfaceLayoutInfo),
            )
        }

        // Non-Press layout pack retains density listSpacing between display toggle cards.
        composeRule.runOnIdle {
            highContrast = false
            activePack = LayoutPacks.DEFAULT
            host.setLayout(LayoutPacks.DEFAULT.key)
        }
        composeRule.waitForIdle()
        val defaultToggle0 = composeRule.onNodeWithTag(toggleTags[0]).getUnclippedBoundsInRoot()
        val defaultToggle1 = composeRule.onNodeWithTag(toggleTags[1]).getUnclippedBoundsInRoot()
        val defaultGap = defaultToggle1.top.value - defaultToggle0.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press AppearanceLayoutsDisplayToggles to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun aoDanceDeckStacksCardsFlushOnPressAndPreservesListSpacingOnDefault() {
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, scheme, extra)
        val pressCardStyle = resolveThemedSurfaceStyle(
            look = pressLook,
            colorScheme = scheme,
            role = ThemedSurfaceRole.CARD,
            shape = null,
            containerColor = scheme.surfaceContainer,
            contentColor = null,
            border = null,
            borderColor = null,
            useDefaultBorder = true,
            tonalElevation = null,
            shadowElevation = null,
        )
        assertEquals(RectangleShape, pressLook.cardShape)
        assertEquals(RectangleShape, pressCardStyle.shape)

        var activePack by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = activePack) {
                AoDanceDeckPane(
                    beatClock = BeatClockSnapshot(bpm = 124f, beatCount = 4L, beatInBar = 1),
                    danceDeck = DanceDeckState(),
                    syncedDance = SyncedGroupDanceState(),
                    activePreviewAnimId = null,
                    onTapTempo = {},
                    onClearManualTempo = {},
                    onSelectBarInterval = {},
                    onTogglePlayback = {},
                    onStartSyncedGroup = {},
                    onOpenInviteNearby = {},
                    onAcceptSyncInvite = {},
                    onDeclineSyncInvite = {},
                    onLeaveSyncedGroup = {},
                    onAddDance = {},
                    onPlayDanceNow = {},
                    onTogglePreviewDance = { _, _ -> },
                    onMoveDance = { _, _ -> },
                    onRemoveDance = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressClock = composeRule.onNodeWithTag("ao_dance_beat_clock_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressSync = composeRule.onNodeWithTag("ao_dance_sync_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressSync.top.value - pressClock.bottom.value
        assertTrue("Expected 0dp gap between Dance Deck cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultClock = composeRule.onNodeWithTag("ao_dance_beat_clock_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultSync = composeRule.onNodeWithTag("ao_dance_sync_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultSync.top.value - defaultClock.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press Dance Deck cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun offlineNotecardSlurlsStackCardsFlushOnPressAndPreserveListSpacingOnDefault() {
        val notecard = OpenedOfflineNotecard(
            entry = OfflineInventorySearchEntry(
                item = OfflineInventoryItem(
                    id = "notecard-1",
                    parentId = "folder-1",
                    name = "Club Destinations",
                    assetType = 7,
                ),
                folderPath = "Notecards",
                inOutfitFolder = false,
                isNotecardCached = true,
            ),
            bodyText = "Saved landmarks for tonight's live set.",
            slurls = listOf(
                SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25),
                SlurlDestination(region = "Caledon", x = 64, y = 192, z = 30),
            ),
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                OfflineNotecardReaderSheet(
                    notecard = notecard,
                    onCopyText = { _, _, _ -> },
                    onConnectAndTeleport = {},
                    onSaveAsOutboxDraft = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressCard0 = composeRule.onNodeWithTag("offline_notecard_slurl_card_0").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressCard1 = composeRule.onNodeWithTag("offline_notecard_slurl_card_1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressCard1.top.value - pressCard0.bottom.value
        assertTrue("Expected 0dp gap between offline notecard SLURL cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultCard0 = composeRule.onNodeWithTag("offline_notecard_slurl_card_0").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultCard1 = composeRule.onNodeWithTag("offline_notecard_slurl_card_1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultCard1.top.value - defaultCard0.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press offline notecard SLURL cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun groupScheduledNoticesStackCardsFlushOnPressWithHeadingSeparationAndPreserveListSpacingOnDefault() {
        val notices = listOf(
            ScheduledGroupNotice(
                id = "notice-1",
                accountScope = "agni:aria",
                groupId = UUID.fromString("00000000-0000-4000-8000-000000000801").toString(),
                groupName = "Builders Guild",
                subject = "Opening Night",
                body = "Doors open at 7 PM SLT.",
                scheduledAtMs = 1_700_000_200_000L,
                status = ScheduledNoticeStatus.PENDING,
            ),
            ScheduledGroupNotice(
                id = "notice-2",
                accountScope = "agni:aria",
                groupId = UUID.fromString("00000000-0000-4000-8000-000000000801").toString(),
                groupName = "Builders Guild",
                subject = "Workshop Reminder",
                body = "Bring your mesh templates.",
                scheduledAtMs = 1_700_000_300_000L,
                status = ScheduledNoticeStatus.PENDING,
            ),
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ScheduledNoticesQueueCard(
                    scheduledNotices = notices,
                    isConnected = true,
                    onSendNow = {},
                    onCancelNotice = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressHeading = composeRule.onNodeWithTag("group_scheduled_notices_heading").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressCard1 = composeRule.onNodeWithTag("group_scheduled_notice_card_notice-1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressCard2 = composeRule.onNodeWithTag("group_scheduled_notice_card_notice-2").assertIsDisplayed().getUnclippedBoundsInRoot()
        val headingGap = pressCard1.top.value - pressHeading.bottom.value
        assertTrue("Expected readable separation (>= 5dp) below scheduled notices heading on Press, actual=$headingGap dp", headingGap >= 5f)
        val pressGap = pressCard2.top.value - pressCard1.bottom.value
        assertTrue("Expected 0dp gap between scheduled notice cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultCard1 = composeRule.onNodeWithTag("group_scheduled_notice_card_notice-1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultCard2 = composeRule.onNodeWithTag("group_scheduled_notice_card_notice-2").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultCard2.top.value - defaultCard1.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press scheduled notice cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun wornHudMacrosStackCardsFlushOnPressAndPreserveListSpacingOnDefault() {
        val macros = listOf(
            HudTapMacro(
                id = "macro-1",
                label = "Toggle Glow",
                hudKey = HudStableKey.ObjectUuid(UUID.fromString("00000000-0000-4000-8000-000000000901")),
                hudLabel = "Cyber HUD",
            ),
            HudTapMacro(
                id = "macro-2",
                label = "Pose Stand",
                hudKey = HudStableKey.ObjectUuid(UUID.fromString("00000000-0000-4000-8000-000000000901")),
                hudLabel = "Cyber HUD",
            ),
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                WornHudPanel(
                    wornHuds = emptyList(),
                    visibleHudIds = emptyList(),
                    detachedHuds = emptyList(),
                    viewportHeightPx = 1200,
                    hudScaleFor = { 1f },
                    canReattach = { false },
                    hasSharedMedia = { false },
                    statusMessage = null,
                    statusIsError = false,
                    onShowAll = {},
                    onHideAll = {},
                    onOpenScaleAndPadding = {},
                    onToggleHudVisibility = {},
                    onOpenHudMedia = {},
                    onAdjustHud = {},
                    onDetachHud = {},
                    onReattachHud = {},
                    onClose = {},
                    hudTapMacros = macros,
                    includePanelChrome = false,
                )
            }
        }
        composeRule.waitForIdle()

        val pressMacro1 = composeRule.onNodeWithTag("world_hud_macro_row_macro-1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressMacro2 = composeRule.onNodeWithTag("world_hud_macro_row_macro-2").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressMacro2.top.value - pressMacro1.bottom.value
        assertTrue("Expected 0dp gap between HUD macro cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultMacro1 = composeRule.onNodeWithTag("world_hud_macro_row_macro-1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultMacro2 = composeRule.onNodeWithTag("world_hud_macro_row_macro-2").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultMacro2.top.value - defaultMacro1.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press HUD macro cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun radarAlertsSheetStacksSectionsFlushOnPressWithHeadingSeparationAndPreservesSectionSpacingOnDefault() {
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                RadarPresenceAlertsBottomSheet(
                    chatRangeEnabled = true,
                    onChatRangeChange = {},
                    drawDistanceEnabled = false,
                    onDrawDistanceChange = {},
                    regionEnabled = true,
                    onRegionChange = {},
                    localChatEnabled = true,
                    onLocalChatChange = {},
                    toastEnabled = true,
                    onToastChange = {},
                    soundEnabled = false,
                    onSoundChange = {},
                    backgroundEnabled = false,
                    onBackgroundChange = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressZonesHeading = composeRule.onNodeWithTag("radar_alerts_zones_heading").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressZonesCard = composeRule.onNodeWithTag("radar_alerts_zones_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressZonesSection = composeRule.onNodeWithTag("radar_alerts_zones_section").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressDeliverySection = composeRule.onNodeWithTag("radar_alerts_delivery_section").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressDeliveryHeading = composeRule.onNodeWithTag("radar_alerts_delivery_heading").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressDeliveryCard = composeRule.onNodeWithTag("radar_alerts_delivery_card").assertIsDisplayed().getUnclippedBoundsInRoot()

        val zonesHeadingGap = pressZonesCard.top.value - pressZonesHeading.bottom.value
        assertTrue("Expected readable separation (>= 5dp) below Zones heading on Press, actual=$zonesHeadingGap dp", zonesHeadingGap >= 5f)
        val deliveryHeadingGap = pressDeliveryCard.top.value - pressDeliveryHeading.bottom.value
        assertTrue("Expected readable separation (>= 5dp) below Delivery heading on Press, actual=$deliveryHeadingGap dp", deliveryHeadingGap >= 5f)
        val pressSectionGap = pressDeliverySection.top.value - pressZonesSection.bottom.value
        assertTrue("Expected 0dp sectionCardStackSpacing gap between Radar Alerts sections on Press, actual=$pressSectionGap dp", abs(pressSectionGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultZonesSection = composeRule.onNodeWithTag("radar_alerts_zones_section").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultDeliverySection = composeRule.onNodeWithTag("radar_alerts_delivery_section").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultSectionGap = defaultDeliverySection.top.value - defaultZonesSection.bottom.value
        val expectedSectionSpacing = LookResolver.densityTokensFor(LayoutPacks.DEFAULT).sectionSpacing.value
        assertTrue(
            "Expected non-Press Radar Alerts sections to retain ~$expectedSectionSpacing dp sectionSpacing, actual=$defaultSectionGap dp",
            abs(defaultSectionGap - expectedSectionSpacing) <= 1.5f,
        )
    }

    @Test
    fun groupLandAndMoneyTabStacksFlushOnPressAndPreservesListSpacingOnDefault() {
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000000951")
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                GroupLandAndMoneyTab(
                    groupId = groupId,
                    personalContribution = 1024,
                    totalContributed = 4096,
                    parcelsState = GroupParcelsState(groupId = groupId, hasReceivedReply = true, complete = true),
                    accountingState = GroupAccountingState(groupId = groupId),
                    canViewAccounting = false,
                    activeSubView = GroupAccountingSubView.PLANNING,
                    onSelectSubView = {},
                    onSelectInterval = {},
                    onApplyContribution = { GroupContributionResult.Submitted },
                    onTeleportToParcel = {},
                    onRefreshParcels = {},
                    onRefreshAccounting = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressTier = composeRule.onNodeWithTag("group_land_tier_panel").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressParcels = composeRule.onNodeWithTag("group_land_parcels_panel").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressParcels.top.value - pressTier.bottom.value
        assertTrue("Expected 0dp gap between Group Land & Money cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultTier = composeRule.onNodeWithTag("group_land_tier_panel").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultParcels = composeRule.onNodeWithTag("group_land_parcels_panel").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultParcels.top.value - defaultTier.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press Group Land & Money cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun myLandScreenStacksParcelsFlushOnPressWithHeaderSeparationAndPreservesSectionSpacingOnDefault() {
        val ownerId = UUID.fromString("00000000-0000-4000-8000-000000000952")
        val state = LandHoldingsState(
            parcels = listOf(
                GroupParcelInfo(
                    ownerId = ownerId,
                    name = "Coral Cove Beach",
                    actualArea = 1024,
                    billableArea = 1024,
                    globalX = 256_128f,
                    globalY = 256_064f,
                    globalZ = 22f,
                    simName = "Blake Sea",
                    productSku = "056",
                ),
                GroupParcelInfo(
                    ownerId = ownerId,
                    name = "Skyline Workshop",
                    actualArea = 512,
                    billableArea = 0,
                    globalX = 256_210f,
                    globalY = 256_044f,
                    globalZ = 300f,
                    simName = "Caledon Oxbridge",
                    productSku = "023",
                ),
            ),
            totalParcelArea = 1536,
            totalBillableArea = 1024,
            tier = LandTierSummary(allowedSqm = 4096, committedSqm = 2560, hasReceivedTier = true),
            loading = false,
            complete = true,
            hasReceivedReply = true,
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                MyLandScreenContent(
                    state = state,
                    onRefresh = {},
                    onTeleportToParcel = {},
                    onShowParcelOnMap = {},
                    onOpenGroupContribution = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressTier = composeRule.onNodeWithTag("my_land_tier_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressHeaderToggle = composeRule.onNodeWithTag("my_land_search_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressParcel0 = composeRule.onNodeWithTag("my_land_parcel_card_0").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressParcel1 = composeRule.onNodeWithTag("my_land_parcel_card_1").assertIsDisplayed().getUnclippedBoundsInRoot()

        val tierToHeaderGap = pressHeaderToggle.top.value - pressTier.bottom.value
        assertTrue("Expected separation (>= 5dp) between tier card and parcels header on Press, actual=$tierToHeaderGap dp", tierToHeaderGap >= 5f)
        val headerToParcelGap = pressParcel0.top.value - pressHeaderToggle.bottom.value
        assertTrue("Expected separation (>= 5dp) between parcels header and first parcel card on Press, actual=$headerToParcelGap dp", headerToParcelGap >= 5f)
        val pressParcelGap = pressParcel1.top.value - pressParcel0.bottom.value
        assertTrue("Expected 0dp sectionCardStackSpacing gap between My Land parcel cards on Press, actual=$pressParcelGap dp", abs(pressParcelGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultParcel0 = composeRule.onNodeWithTag("my_land_parcel_card_0").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultParcel1 = composeRule.onNodeWithTag("my_land_parcel_card_1").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultParcel1.top.value - defaultParcel0.bottom.value
        val expectedSectionSpacing = LookResolver.densityTokensFor(LayoutPacks.DEFAULT).sectionSpacing.value
        assertTrue(
            "Expected non-Press My Land parcel cards to retain ~$expectedSectionSpacing dp sectionSpacing, actual=$defaultGap dp",
            abs(defaultGap - expectedSectionSpacing) <= 1.5f,
        )
    }

    @Test
    fun regionTrackerStacksFlushOnPressInBothLazyColumnAndUnifiedScrollColumn() {
        val items = listOf(
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "Ahern", customLabel = "Sandbox"),
                live = TrackedRegionLiveState(
                    status = RegionTrackerStatus.ONLINE,
                    rating = RegionRatingKind.GENERAL,
                    agents = 14,
                    updatedAtMs = 1_000L,
                ),
            ),
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "Morris", customLabel = "Infohub"),
                live = TrackedRegionLiveState(
                    status = RegionTrackerStatus.ONLINE,
                    rating = RegionRatingKind.MODERATE,
                    agents = 8,
                    updatedAtMs = 1_000L,
                ),
            ),
        )
        val uiState = RegionTrackerUiState(items = items, sortMode = RegionTrackerSortMode.AGENTS)
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        var unifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        PlacesRegionTrackerTabContent(
                            state = uiState,
                            isConnected = true,
                            canTeleport = true,
                            onVisibilityChanged = { _, _ -> },
                            onRefreshNow = {},
                            onSelectSortMode = {},
                            onAddRegion = { _, _ -> TrackRegionResult.ADDED },
                            onEditLabel = { _, _ -> },
                            onRemoveRegion = {},
                            onTeleportRegion = {},
                            onOpenOnMap = {},
                            onStatusMessage = { _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pressLazyA = composeRule.onNodeWithTag("region_tracker_card_ahern").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressLazyB = composeRule.onNodeWithTag("region_tracker_card_morris").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 0dp gap in Region Tracker LazyColumn on Press, actual=${pressLazyB.top.value - pressLazyA.bottom.value} dp",
            abs(pressLazyB.top.value - pressLazyA.bottom.value) <= 1f,
        )

        composeRule.runOnIdle { unifiedScroll = true }
        composeRule.waitForIdle()

        val pressColA = composeRule.onNodeWithTag("region_tracker_card_ahern").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressColB = composeRule.onNodeWithTag("region_tracker_card_morris").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 0dp gap in Region Tracker unified-scroll Column on Press, actual=${pressColB.top.value - pressColA.bottom.value} dp",
            abs(pressColB.top.value - pressColA.bottom.value) <= 1f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultColA = composeRule.onNodeWithTag("region_tracker_card_ahern").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultColB = composeRule.onNodeWithTag("region_tracker_card_morris").assertIsDisplayed().getUnclippedBoundsInRoot()
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press Region Tracker Column to retain ~$expectedDefaultSpacing dp spacing, actual=${defaultColB.top.value - defaultColA.bottom.value} dp",
            abs((defaultColB.top.value - defaultColA.bottom.value) - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun estateTopObjectsStacksFlushOnPressInBothLazyColumnAndUnifiedScrollColumn() {
        val entries = listOf(
            LandStatEntry(
                taskLocalId = 201L,
                taskId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1"),
                locationX = 128f,
                locationY = 94f,
                locationZ = 24f,
                score = 0.84f,
                taskName = "Dance Floor Controller",
                ownerName = "Maya Chen",
            ),
            LandStatEntry(
                taskLocalId = 202L,
                taskId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2"),
                locationX = 64f,
                locationY = 182f,
                locationZ = 22f,
                score = 0.52f,
                taskName = "Vendor Terminal v4",
                ownerName = "Liam Voss",
            ),
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        var unifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                    EstateTopObjectsContent(
                        reportType = LandStatReportType.TOP_SCRIPTS,
                        reportState = LandStatReportState(
                            reportType = LandStatReportType.TOP_SCRIPTS,
                            entries = entries,
                            totalObjectCount = entries.size,
                            isLoading = false,
                            hasReceivedReply = true,
                        ),
                        isConnected = true,
                        filterText = "",
                        sortOrder = LandStatSortOrder.SCORE_DESC,
                        activeBeacon = null,
                        onSelectReportType = {},
                        onFilterChange = {},
                        onToggleSortOrder = {},
                        onToggleBeacon = {},
                        onTeleport = {},
                        onRequestReturn = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val pressLazyA = composeRule.onNodeWithTag("estate_top_object_201").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressLazyB = composeRule.onNodeWithTag("estate_top_object_202").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 0dp gap in Estate Top Objects LazyColumn on Press, actual=${pressLazyB.top.value - pressLazyA.bottom.value} dp",
            abs(pressLazyB.top.value - pressLazyA.bottom.value) <= 1f,
        )

        composeRule.runOnIdle { unifiedScroll = true }
        composeRule.waitForIdle()

        val pressColA = composeRule.onNodeWithTag("estate_top_object_201").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressColB = composeRule.onNodeWithTag("estate_top_object_202").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 0dp gap in Estate Top Objects unified-scroll Column on Press, actual=${pressColB.top.value - pressColA.bottom.value} dp",
            abs(pressColB.top.value - pressColA.bottom.value) <= 1f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultColA = composeRule.onNodeWithTag("estate_top_object_201").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultColB = composeRule.onNodeWithTag("estate_top_object_202").assertIsDisplayed().getUnclippedBoundsInRoot()
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press Estate Top Objects Column to retain ~$expectedDefaultSpacing dp spacing, actual=${defaultColB.top.value - defaultColA.bottom.value} dp",
            abs((defaultColB.top.value - defaultColA.bottom.value) - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun gridConsoleLogsStackFlushOnPressWithControlSeparationAndPreserveListSpacingOnDefault() {
        val host = createHost("press_grid_console_spacing_test")
        host.errorRecoveryManager.clearTelemetry()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE, "all")
        val logA = host.errorRecoveryManager.logTelemetry("NET", "CONNECTED", "Circuit ready")
        val logB = host.errorRecoveryManager.logTelemetry("NET", "CAPS_READY", "Seed caps loaded")
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                Box(Modifier.fillMaxSize()) {
                    GridConsoleScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val pressPause = composeRule.onNodeWithTag("grid_console_pause_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressRowFirst = composeRule.onNodeWithTag("grid_console_log_row_${logB.id}").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressRowSecond = composeRule.onNodeWithTag("grid_console_log_row_${logA.id}").assertIsDisplayed().getUnclippedBoundsInRoot()
        val controlGap = pressRowFirst.top.value - pressPause.bottom.value
        assertTrue("Expected separation (>= 5dp) between console controls and first log row on Press, actual=$controlGap dp", controlGap >= 5f)
        val pressGap = pressRowSecond.top.value - pressRowFirst.bottom.value
        assertTrue("Expected 0dp gap between Grid Console log rows on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultRowFirst = composeRule.onNodeWithTag("grid_console_log_row_${logB.id}").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultRowSecond = composeRule.onNodeWithTag("grid_console_log_row_${logA.id}").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultRowSecond.top.value - defaultRowFirst.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press Grid Console log rows to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun altAccountSwitcherDialogStacksSavedAccountsFlushOnPressAndPreservesListSpacingOnDefault() {
        val host = createHost("press_alt_switcher_spacing_test")
        host.savedAccounts.value = listOf(
            SavedAccountProfile(gridKey = "secondlife", gridLabel = "Second Life", residentName = "Alice.Vance"),
            SavedAccountProfile(gridKey = "secondlife", gridLabel = "Second Life", residentName = "Bob.Sterling"),
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                AltAccountSwitcherDialog(
                    host = host,
                    onOpenPresenceSettings = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressCardA = composeRule.onNodeWithTag("alt_dialog_account_card_secondlife_Alice.Vance").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressCardB = composeRule.onNodeWithTag("alt_dialog_account_card_secondlife_Bob.Sterling").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressCardB.top.value - pressCardA.bottom.value
        assertTrue("Expected 0dp gap between saved account cards on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultCardA = composeRule.onNodeWithTag("alt_dialog_account_card_secondlife_Alice.Vance").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultCardB = composeRule.onNodeWithTag("alt_dialog_account_card_secondlife_Bob.Sterling").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultCardB.top.value - defaultCardA.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press saved account cards to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun themedContentColumnDefaultsToCardStackSpacingOnPressAndListSpacingOnDefault() {
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ThemedContentColumn {
                    ThemedCard(modifier = Modifier.testTag("themed_content_card_a")) {
                        Text("First detail card")
                    }
                    ThemedCard(modifier = Modifier.testTag("themed_content_card_b")) {
                        Text("Second detail card")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pressA = composeRule.onNodeWithTag("themed_content_card_a").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressB = composeRule.onNodeWithTag("themed_content_card_b").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressGap = pressB.top.value - pressA.bottom.value
        assertTrue("Expected 0dp gap in ThemedContentColumn on Press, actual=$pressGap dp", abs(pressGap) <= 1f)

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultA = composeRule.onNodeWithTag("themed_content_card_a").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultB = composeRule.onNodeWithTag("themed_content_card_b").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultGap = defaultB.top.value - defaultA.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press ThemedContentColumn to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }
}

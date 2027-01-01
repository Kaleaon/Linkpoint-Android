package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class MoreNoticesDrawerRoutingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun seedNotifications(
        session: ViewerSession,
        records: List<NotificationRecord>,
    ) {
        setSessionFlow(session, "_notifications", records)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun tappingMoreItemNoticesOpensFullScreenNoticesAndPreservesUnreadStateOnBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closeNotificationDrawer()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "im")
        val _ = host.session.recordMissedVoiceCall(
            IncomingVoiceCall(
                callId = "call-1",
                sessionId = UUID.randomUUID(),
                callerId = UUID.randomUUID(),
                callerName = "Marcus Chen",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                    val drawerOpen by host.notificationDrawerOpen.collectAsStateWithLifecycle()
                    if (drawerOpen) {
                        NotificationCenterDrawer(
                            host = host,
                            onDismiss = host::closeNotificationDrawer,
                        )
                    }
                }
            }
        }

        val _ = composeRule
            .onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_notices"))
        val _ = composeRule
            .onNodeWithTag("more_item_notices_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        val noticesNodeConfig = composeRule.onNodeWithTag("more_item_notices").fetchSemanticsNode().config
        assertEquals(
            app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 1, 1),
            noticesNodeConfig.getOrNull(SemanticsProperties.StateDescription),
        )
        assertFalse(
            "Expected Notices tile merged text not to include bare badge count '1'",
            "1" in noticesNodeConfig.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text },
        )
        val _ = composeRule.onNodeWithTag("more_item_notices").performClick()
        composeRule.waitForIdle()

        assertFalse("Tapping More > Notices must open full-screen NoticesScreen instead of modal drawer", host.notificationDrawerOpen.value)
        assertEquals("NOTICES", host.activeMoreSubscreen.value)
        val _ = composeRule.onNodeWithTag("notices_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notices_summary_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notices_unread_count").assertTextContains("1", substring = true)
        val _ = composeRule.onNodeWithTag("notices_total_count").assertTextContains("1", substring = true)
        val _ = composeRule.onNodeWithTag("notification_mark_all_read").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notification_clear_read").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notification_dnd_row").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("notification_center_drawer").assertDoesNotExist()

        // Navigating back must return to More without auto-clearing unread state.
        val _ = composeRule.onNodeWithTag("more_back_button").performClick()
        composeRule.waitForIdle()

        assertEquals(null, host.activeMoreSubscreen.value)
        assertEquals(1, host.session.unreadNotificationCount.value)
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()
    }

    @Test
    fun programmaticPendingMoreNavigationToNoticesOpensNoticesScreenAndKeepsSubscreenActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closeNotificationDrawer()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                    val drawerOpen by host.notificationDrawerOpen.collectAsStateWithLifecycle()
                    if (drawerOpen) {
                        NotificationCenterDrawer(
                            host = host,
                            onDismiss = host::closeNotificationDrawer,
                        )
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            host.pendingMoreNavigation.value = 42L to "NOTICES"
        }
        composeRule.waitForIdle()

        assertFalse("Programmatic NOTICES navigation must open NoticesScreen rather than drawer", host.notificationDrawerOpen.value)
        assertEquals("NOTICES", host.activeMoreSubscreen.value)
        assertEquals(
            ScreenSubViewRegistry.SCREEN_NOTICES,
            resolveSubViewKey(NavDestination.MORE, host.activeMoreSubscreen.value, null, null),
        )
        val _ = composeRule.onNodeWithTag("notices_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("notification_center_drawer").assertDoesNotExist()
        assertEquals(null, host.pendingMoreNavigation.value)
    }

    @Test
    fun noticesScreenSubViewSwitchingFiltersCardsAndMarkAllReadClearsNewBadges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "im")

        seedNotifications(
            host.session,
            listOf(
                NotificationRecord(
                    id = "group-1",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Builder Club Meetup",
                    body = "Starts at 6 PM SLT.",
                    timestampMs = 1_700_000_000_003L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "link-1",
                    category = NotificationCategory.LINKS,
                    kind = NotificationKind.WEB_LINK,
                    title = "Event Schedule Link",
                    body = "Open schedule",
                    url = "https://example.com/schedule",
                    host = "example.com",
                    timestampMs = 1_700_000_000_002L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "sys-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Restart",
                    body = "Region restarting in 5 minutes.",
                    timestampMs = 1_700_000_000_001L,
                    status = NotificationStatus.UNREAD,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NoticesScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Summary counts reflect all 3 unread / 3 total items.
        val _ = composeRule.onNodeWithTag("notices_unread_count").assertTextContains("3", substring = true)
        val _ = composeRule.onNodeWithTag("notices_total_count").assertTextContains("3", substring = true)

        // IM sub-view shows ACTIONABLE and LINKS cards with NEW badges, and hides ALERTS.
        val _ = composeRule.onNodeWithText("Builder Club Meetup").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_new_badge_group-1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Event Schedule Link").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_new_badge_link-1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Region Restart").assertDoesNotExist()

        // Switching to SYSTEM sub-view immediately filters to ALERTS with severity accent and NEW badge.
        composeRule.runOnUiThread {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "system")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Region Restart").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_severity_accent_sys-1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_new_badge_sys-1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Builder Club Meetup").assertDoesNotExist()

        // Tapping MARK ALL READ clears unread count and removes NEW badges.
        val _ = composeRule.onNodeWithTag("notification_mark_all_read").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notices_unread_count").assertTextContains("0", substring = true)
        composeRule.onNodeWithTag("notification_new_badge_sys-1", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun notificationCenterDrawerReusesSummaryNewBadgeAndSupportsOpenFullScreenAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var fullScreenClicks = 0

        seedNotifications(
            host.session,
            listOf(
                NotificationRecord(
                    id = "drawer-alert-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Parcel Broadcast",
                    body = "Live DJ set starting soon.",
                    timestampMs = 1_700_000_000_010L,
                    status = NotificationStatus.UNREAD,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotificationCenterDrawer(
                    host = host,
                    onDismiss = {},
                    onOpenFullScreen = { fullScreenClicks++ },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notification_center_drawer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notices_summary_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_new_badge_drawer-alert-1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_severity_accent_drawer-alert-1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_drawer_open_full_screen")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, fullScreenClicks)
    }

    @Test
    fun resolveNotificationAlertSeverityAndSubViewFilterCoverAllCategories() {
        val criticalAlert = NotificationRecord(
            id = "a1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.MISSED_VOICE_CALL,
            title = "Missed Call",
            timestampMs = 1L,
        )
        val warningAlert = NotificationRecord(
            id = "a2",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Notice",
            timestampMs = 2L,
        )
        val successFriendAlert = NotificationRecord(
            id = "a3",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.FRIEND_PRESENCE,
            title = "Friend Online",
            referenceId = NotificationRecord.FRIEND_PRESENCE_ONLINE,
            timestampMs = 3L,
        )
        val unverifiedSystemAlert = NotificationRecord(
            id = "a4",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Inventory Sync Complete",
            body = "All recent group attachments are saved and ready.",
            timestampMs = 31L,
        )
        val offlineFriendAlert = NotificationRecord(
            id = "a5",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.FRIEND_PRESENCE,
            title = "Friend Offline",
            referenceId = NotificationRecord.FRIEND_PRESENCE_OFFLINE,
            timestampMs = 32L,
        )
        val linkNotice = NotificationRecord(
            id = "l1",
            category = NotificationCategory.LINKS,
            kind = NotificationKind.WEB_LINK,
            title = "External URL",
            timestampMs = 4L,
        )
        val actionableNotice = NotificationRecord(
            id = "g1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.GROUP_NOTICE,
            title = "Group Update",
            timestampMs = 5L,
        )

        assertEquals(NotificationAlertSeverity.CRITICAL, resolveNotificationAlertSeverity(criticalAlert))
        assertEquals(NotificationAlertSeverity.WARNING, resolveNotificationAlertSeverity(warningAlert))
        assertEquals(NotificationAlertSeverity.SUCCESS, resolveNotificationAlertSeverity(successFriendAlert))
        assertEquals(NotificationAlertSeverity.WARNING, resolveNotificationAlertSeverity(unverifiedSystemAlert))
        assertEquals(NotificationAlertSeverity.WARNING, resolveNotificationAlertSeverity(unverifiedSystemAlert.copy(body = "Not saved; operation is not ready.")))
        assertEquals(NotificationAlertSeverity.INFO, resolveNotificationAlertSeverity(successFriendAlert.copy(referenceId = null)))
        assertEquals(NotificationAlertSeverity.INFO, resolveNotificationAlertSeverity(offlineFriendAlert))
        assertEquals(null, resolveNotificationAlertSeverity(linkNotice))
        assertEquals(null, resolveNotificationAlertSeverity(actionableNotice))

        val all = listOf(criticalAlert, warningAlert, successFriendAlert, unverifiedSystemAlert, offlineFriendAlert, linkNotice, actionableNotice)
        assertEquals(listOf("l1", "g1"), filterNoticesForSubView(all, "im").map { it.id })
        assertEquals(listOf("l1", "g1"), filterNoticesForSubView(all, null).map { it.id })
        assertEquals(listOf("a1", "a2", "a3", "a4", "a5"), filterNoticesForSubView(all, "system").map { it.id })
    }

    @Test
    fun attachedGroupNoticeShowsDismissOpenGroupChatButNeverTeleportsByName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.openNotificationDrawer()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "im")

        val groupId = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val noticeId = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")
        val landmarkAssetId = UUID.fromString("cccccccc-1111-2222-3333-444444444444")

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_allLandmarks",
            listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Bay City Plaza",
                    assetType = 3,
                    invType = 3,
                    description = "Event landmark",
                    assetId = landmarkAssetId,
                ),
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Bay City Plaza",
                    assetType = 3,
                    invType = 3,
                    description = "Different destination with identical name",
                    assetId = UUID.randomUUID(),
                ),
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Unrelated landmark",
                    assetType = 3,
                    invType = 3,
                    description = "Different destination",
                    assetId = UUID.randomUUID(),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = noticeId,
                    groupId = groupId,
                    groupName = "Bay City Builders",
                    senderName = "Nora Vance",
                    subject = "Weekend Build Fair",
                    body = "Join us at the main square for live demos.",
                    timestampMs = 1_700_000_000_100L,
                    hasAttachment = true,
                    attachmentAssetType = 3,
                    attachmentName = "Bay City Plaza",
                    attachmentState = NoticeAttachmentState.AVAILABLE,
                ),
            ),
        )
        seedNotifications(
            host.session,
            listOf(
                NotificationRecord(
                    id = "group-lm-1",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Weekend Build Fair",
                    subtitle = "Bay City Builders",
                    body = "Join us at the main square for live demos.",
                    timestampMs = 1_700_000_000_100L,
                    status = NotificationStatus.UNREAD,
                    referenceId = noticeId.toString(),
                    groupId = groupId.toString(),
                    hasAttachment = true,
                    attachmentName = "Bay City Plaza",
                    attachmentTypeLabel = "Landmark",
                    attachmentAssetType = 3,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NoticesScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notif_group_notice_save_group-lm-1").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("notif_group_notice_teleport_group-lm-1").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("notif_group_notice_open_chat_group-lm-1").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("notif_group_notice_dismiss_group-lm-1").assertIsDisplayed().assertIsEnabled()

        val originalShield = host.privacyShieldState.value.manualEnabled
        try {
            composeRule.runOnUiThread { host.setPrivacyShieldManualEnabled(true) }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("notif_group_notice_open_chat_group-lm-1").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("notif_group_notice_save_group-lm-1").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("notif_group_notice_dismiss_group-lm-1").assertIsEnabled()
        } finally {
            composeRule.runOnUiThread { host.setPrivacyShieldManualEnabled(originalShield) }
            composeRule.waitForIdle()
        }

        val _ = composeRule.onNodeWithTag("notif_group_notice_open_chat_group-lm-1").performClick()
        composeRule.waitForIdle()

        assertEquals(groupId to "Bay City Builders", host.groupTarget.value)
        assertFalse("Open Group Chat must close the notification drawer", host.notificationDrawerOpen.value)
        assertEquals("CHAT", host.pendingTabNavigation.value?.second)

        // Disconnected state keeps Save Attachment disabled; uncorrelated Teleport is absent.
        composeRule.runOnUiThread {
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notif_group_notice_save_group-lm-1").assertIsNotEnabled()
        composeRule.onNodeWithTag("notif_group_notice_teleport_group-lm-1").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("notif_group_notice_dismiss_group-lm-1").assertIsEnabled()
    }

    @Test
    fun groupNoticeOmitsOpenGroupChatForZeroGroupIdAndOmitsTeleportWhenLandmarkUnavailable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "im")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_allLandmarks", emptyList<InventoryItem>())
        setSessionFlow(host.session, "_groupNotices", emptyList<GroupNotice>())

        seedNotifications(
            host.session,
            listOf(
                NotificationRecord(
                    id = "group-no-id",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Legacy Notice",
                    body = "Attachment no longer live.",
                    timestampMs = 1_700_000_000_200L,
                    status = NotificationStatus.UNREAD,
                    groupId = UUID(0L, 0L).toString(),
                    hasAttachment = true,
                    attachmentName = "Missing Plaza",
                    attachmentTypeLabel = "Landmark",
                    attachmentAssetType = 3,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NoticesScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("notif_group_notice_open_chat_group-no-id").assertDoesNotExist()
        composeRule.onNodeWithTag("notif_group_notice_teleport_group-no-id").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("notif_group_notice_dismiss_group-no-id").assertIsDisplayed()
    }

    @Test
    fun offerCardsRenderTypedAcceptLabelsIconsAndInlineInventoryPreviewTile() {
        val lure = PendingOffer.Lure(UUID.randomUUID(), "Maya Lin", "Come see the gallery deck.")
        val tpRequest = PendingOffer.TeleportRequest(UUID.randomUUID(), "Kira", "TP me please", UUID.randomUUID())
        val invOffer = PendingOffer.InventoryOffer(
            id = UUID.fromString("dddddddd-1111-2222-3333-444444444444"),
            fromName = "Alex Rivera",
            text = "Neon Jacket Box",
            fromId = UUID.randomUUID(),
            assetType = 6,
        )
        val friendOffer = PendingOffer.Friend(UUID.randomUUID(), "Sam", "Be friends?")
        val groupInvite = PendingOffer.GroupInvitation(
            id = UUID.randomUUID(),
            fromName = "Nora",
            text = "Join Builders",
            groupId = UUID.randomUUID(),
            groupName = "Bay City Builders",
        )
        val conferenceInvite = PendingOffer.ConferenceInvitation(
            id = UUID.randomUUID(),
            fromName = "Eli",
            text = "Join roundtable",
            sessionId = UUID.randomUUID(),
            sessionName = "Roundtable",
        )

        assertEquals(
            OfferAcceptActionSpec(R.string.shell_notification_center_accept_teleport, LinkpointIcons.World.TeleportZap),
            resolveOfferAcceptActionSpec(lure),
        )
        assertEquals(
            OfferAcceptActionSpec(R.string.shell_notification_center_send_teleport, LinkpointIcons.World.TeleportZap),
            resolveOfferAcceptActionSpec(tpRequest),
        )
        assertEquals(
            OfferAcceptActionSpec(R.string.shell_notification_center_accept_item, LinkpointIcons.Inventory.Object),
            resolveOfferAcceptActionSpec(invOffer),
        )
        assertEquals(
            OfferAcceptActionSpec(R.string.shell_notification_center_accept_friend, LinkpointIcons.Avatar.AddFriend),
            resolveOfferAcceptActionSpec(friendOffer),
        )
        assertEquals(
            OfferAcceptActionSpec(R.string.shell_notification_center_join_group, LinkpointIcons.Avatar.NearbyGroup),
            resolveOfferAcceptActionSpec(groupInvite),
        )
        assertEquals(
            OfferAcceptActionSpec(R.string.shell_notification_center_join_chat, LinkpointIcons.Comms.Chat),
            resolveOfferAcceptActionSpec(conferenceInvite),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "im")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_offers", listOf(lure, invOffer))
        seedNotifications(
            host.session,
            listOf(
                NotificationRecord(
                    id = "offer-lure-1",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.OFFER,
                    title = "Teleport Offer",
                    subtitle = "From Maya Lin",
                    body = "Come see the gallery deck.",
                    timestampMs = 1_700_000_000_301L,
                    status = NotificationStatus.UNREAD,
                    referenceId = lure.id.toString(),
                    offerSubtype = NotificationOfferSubtype.LURE,
                ),
                NotificationRecord(
                    id = "offer-inv-1",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.OFFER,
                    title = "Inventory Offer",
                    subtitle = "From Alex Rivera",
                    body = "Here is the outfit box for tonight.",
                    timestampMs = 1_700_000_000_300L,
                    status = NotificationStatus.UNREAD,
                    referenceId = invOffer.id.toString(),
                    offerSubtype = NotificationOfferSubtype.INVENTORY,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NoticesScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notif_offer_accept_offer-lure-1")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Accept Teleport")
        val _ = composeRule.onNodeWithTag("notif_offer_accept_offer-inv-1")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Accept Item")
        val _ = composeRule.onNodeWithTag("notif_offer_inventory_preview_offer-inv-1", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Neon Jacket Box (Object)", useUnmergedTree = true)
            .assertIsDisplayed()

        val preview = composeRule.onNodeWithTag("notif_offer_inventory_preview_offer-inv-1", useUnmergedTree = true)
        val relayId = UUID.randomUUID()
        val originalShield = host.privacyShieldState.value.manualEnabled
        val originalRlva = host.rlvaEnabled.value
        try {
            composeRule.runOnUiThread { host.setPrivacyShieldManualEnabled(true) }
            composeRule.waitForIdle()
            preview.assertDoesNotExist()
            composeRule.onNodeWithText("Neon Jacket Box (Object)", useUnmergedTree = true).assertDoesNotExist()

            composeRule.runOnUiThread {
                host.setPrivacyShieldManualEnabled(false)
                host.setRlvaEnabled(true)
            }
            for (restriction in listOf("showinv", "shownames", "showloc")) {
                composeRule.runOnUiThread {
                    val _ = host.session.rlva.processCommand(relayId, "Relay", "@$restriction=n")
                    setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
                }
                composeRule.waitForIdle()
                preview.assertDoesNotExist()

                composeRule.runOnUiThread {
                    val _ = host.session.rlva.processCommand(relayId, "Relay", "@$restriction=y")
                    setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
                }
                composeRule.waitForIdle()
                val _ = preview.assertIsDisplayed()
            }

            // A persisted subtype without a current live offer is not an item preview or accept action.
            composeRule.runOnUiThread {
                setSessionFlow(host.session, "_offers", listOf(lure))
            }
            composeRule.waitForIdle()
            preview.assertDoesNotExist()
            composeRule.onNodeWithTag("notif_offer_accept_offer-inv-1").assertDoesNotExist()
        } finally {
            composeRule.runOnUiThread {
                val _ = host.session.rlva.processCommand(relayId, "Relay", "@clear")
                setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
                host.setRlvaEnabled(originalRlva)
                host.setPrivacyShieldManualEnabled(originalShield)
            }
        }
    }
}

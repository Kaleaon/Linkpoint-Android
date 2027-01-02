package app.linkpoint.viewer

import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPresentationCoordinatorTest {

    private fun alertRecord(
        id: String,
        body: String,
        modal: Boolean = false,
        title: String = "Simulator Alert",
        subtitle: String = "",
    ) = NotificationRecord(
        id = id,
        category = NotificationCategory.ALERTS,
        kind = NotificationKind.SIMULATOR_ALERT,
        title = title,
        subtitle = subtitle,
        body = body,
        timestampMs = 1_000L,
        status = NotificationStatus.UNREAD,
        modal = modal,
    )

    private fun webLinkRecord(
        id: String,
        url: String,
        host: String,
        sender: String = "Info Kiosk Sign",
        body: String = "Visit guide",
    ) = NotificationRecord(
        id = id,
        category = NotificationCategory.LINKS,
        kind = NotificationKind.WEB_LINK,
        title = "Web Link Request",
        subtitle = sender,
        body = body,
        timestampMs = 1_000L,
        status = NotificationStatus.UNREAD,
        url = url,
        host = host,
    )

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun nonModalAlertShowsToastPlaysSoundAndAutoDismissesWithoutMarkingRead() = runTest {
        val soundedRecords = mutableListOf<NotificationRecord>()
        val markedRead = mutableListOf<String>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { false },
            onPlayAlertSound = { soundedRecords.add(it) },
            onMarkNotificationRead = { markedRead.add(it) },
            toastAutoDismissMs = 80L,
        )

        val alert = alertRecord(id = "a1", body = "Welcome to Caledon")
        coordinator.onLiveNotification(alert)

        assertEquals(listOf(alert), coordinator.activeAlertToasts.value)
        assertEquals(listOf(alert), soundedRecords)
        assertTrue(markedRead.isEmpty())

        // Advance virtual time for auto-dismiss timer to fire.
        advanceTimeBy(80L)
        runCurrent()
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())
        assertTrue("Auto-dismiss must leave notification unread in drawer", markedRead.isEmpty())
    }

    @Test
    fun manualToastDismissCancelsTimerAndMarksReadIncludingCoalescedDuplicates() = runTest {
        var now = 10_000L
        var soundCount = 0
        val markedRead = mutableListOf<String>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { false },
            onPlayAlertSound = { _ -> soundCount++ },
            onMarkNotificationRead = { markedRead.add(it) },
            clockMs = { now },
            toastAutoDismissMs = 5_000L,
        )

        val first = alertRecord(id = "a1", body = "Script ping")
        val dup = alertRecord(id = "a2", body = "Script ping")
        coordinator.onLiveNotification(first)
        now += 1_500L
        coordinator.onLiveNotification(dup)

        // Coalesced within 3 seconds: still 1 toast, 1 sound.
        assertEquals(1, coordinator.activeAlertToasts.value.size)
        assertEquals("a1", coordinator.activeAlertToasts.value.first().id)
        assertEquals(1, soundCount)

        coordinator.dismissAlertToast("a1")
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())
        assertEquals(listOf("a1", "a2"), markedRead)

        // After 3-second window elapses, an identical message is allowed again.
        now += 3_100L
        val afterWindow = alertRecord(id = "a3", body = "Script ping")
        coordinator.onLiveNotification(afterWindow)
        assertEquals(1, coordinator.activeAlertToasts.value.size)
        assertEquals("a3", coordinator.activeAlertToasts.value.first().id)
        assertEquals(2, soundCount)

        coordinator.reset()
    }

    @Test
    fun visibleToastsAreCappedAtTwoAndEvictOldest() = runTest {
        var soundCount = 0
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { false },
            onPlayAlertSound = { _ -> soundCount++ },
            onMarkNotificationRead = {},
            toastAutoDismissMs = 5_000L,
        )

        coordinator.onLiveNotification(alertRecord(id = "a1", body = "Alert 1"))
        coordinator.onLiveNotification(alertRecord(id = "a2", body = "Alert 2"))
        coordinator.onLiveNotification(alertRecord(id = "a3", body = "Alert 3"))

        assertEquals(listOf("a2", "a3"), coordinator.activeAlertToasts.value.map { it.id })
        assertEquals(3, soundCount)

        coordinator.reset()
    }

    @Test
    fun modalAlertsAndWebLinksQueueSequentiallyWithoutOverlapping() = runTest {
        val soundedRecords = mutableListOf<NotificationRecord>()
        val markedRead = mutableListOf<String>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { false },
            onPlayAlertSound = { soundedRecords.add(it) },
            onMarkNotificationRead = { markedRead.add(it) },
        )

        val modal1 = alertRecord(id = "m1", body = "Region restart in 5m", modal = true)
        val link1 = webLinkRecord(id = "l1", url = "https://wiki.secondlife.com/1", host = "wiki.secondlife.com")
        val link2 = webLinkRecord(id = "l2", url = "https://wiki.secondlife.com/2", host = "wiki.secondlife.com")
        val modal2 = alertRecord(id = "m2", body = "Estate notice", modal = true)

        coordinator.onLiveNotification(modal1)
        coordinator.onLiveNotification(link1)
        coordinator.onLiveNotification(link2)
        coordinator.onLiveNotification(modal2)

        assertEquals(listOf("m1", "l1", "l2", "m2"), soundedRecords.map { it.id })
        // Only modal1 is active; pendingWebLinkModal stays null while modal alert is open.
        assertEquals("m1", coordinator.activeModalAlert.value?.id)
        assertNull(coordinator.pendingWebLinkModal.value)
        assertEquals(listOf("m1", "m2"), coordinator.pendingModalAlerts.value.map { it.id })

        // Acknowledging modal1 marks it read and promotes modal2.
        coordinator.acknowledgeModalAlert("m1")
        assertEquals(listOf("m1"), markedRead)
        assertEquals("m2", coordinator.activeModalAlert.value?.id)
        assertNull(coordinator.pendingWebLinkModal.value)

        // Acknowledging modal2 promotes queued link1.
        coordinator.acknowledgeModalAlert("m2")
        assertEquals(listOf("m1", "m2"), markedRead)
        assertNull(coordinator.activeModalAlert.value)
        assertEquals("l1", coordinator.pendingWebLinkModal.value?.id)

        // Dismissing link1 (e.g. opened externally so markRead = false) promotes link2 FIFO.
        coordinator.dismissWebLinkCaution(markRead = false)
        assertEquals(listOf("m1", "m2"), markedRead)
        assertEquals("l2", coordinator.pendingWebLinkModal.value?.id)

        // Cancelling link2 marks it read and empties modal state.
        coordinator.dismissWebLinkCaution(markRead = true)
        assertEquals(listOf("m1", "m2", "l2"), markedRead)
        assertNull(coordinator.pendingWebLinkModal.value)
        assertNull(coordinator.activeModalAlert.value)
    }

    @Test
    fun doNotDisturbSuppressesToastsWebLinkPopupsAndChimesButStillSurfacesModalAlerts() = runTest {
        var dnd = true
        var soundCount = 0
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { dnd },
            onPlayAlertSound = { _ -> soundCount++ },
            onMarkNotificationRead = {},
        )

        coordinator.onLiveNotification(alertRecord(id = "t1", body = "Non-modal toast", modal = false))
        coordinator.onLiveNotification(webLinkRecord(id = "l1", url = "https://example.com", host = "example.com"))
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())
        assertNull(coordinator.pendingWebLinkModal.value)
        assertEquals(0, soundCount)

        // Critical modal alert still surfaces under DND, silently.
        val urgent = alertRecord(id = "m1", body = "Region shutting down now", modal = true)
        coordinator.onLiveNotification(urgent)
        assertEquals("m1", coordinator.activeModalAlert.value?.id)
        assertEquals(0, soundCount)

        // Reset clears all state cleanly.
        coordinator.reset()
        assertNull(coordinator.activeModalAlert.value)
        assertTrue(coordinator.pendingModalAlerts.value.isEmpty())
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())
        assertNull(coordinator.pendingWebLinkModal.value)

        dnd = false
    }

    @Test
    fun groupNoticeRoutesToToastRespectsDndCoalescingAndOptionalMarkRead() = runTest {
        var dnd = false
        var now = 5_000L
        val soundedRecords = mutableListOf<NotificationRecord>()
        val markedRead = mutableListOf<String>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { dnd },
            onPlayAlertSound = { soundedRecords.add(it) },
            onMarkNotificationRead = { markedRead.add(it) },
            clockMs = { now },
            toastAutoDismissMs = 5_000L,
        )

        val notice1 = NotificationRecord(
            id = "group_notice_1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.GROUP_NOTICE,
            title = "Weekend Gallery Opening",
            subtitle = "Caledon Arts Collective · From Aria Vance",
            body = "Join us tonight!",
            timestampMs = 5_000L,
            status = NotificationStatus.UNREAD,
            hasAttachment = true,
            attachmentName = "Gallery Welcome Box",
            attachmentTypeLabel = "Object",
        )
        coordinator.onLiveNotification(notice1)
        assertEquals(listOf(notice1), coordinator.activeAlertToasts.value)
        assertEquals(listOf(notice1), soundedRecords)

        // Coalesced identical group notice within 3s window does not duplicate toast or sound.
        val dupNotice = notice1.copy(id = "group_notice_1_dup")
        now += 1_000L
        coordinator.onLiveNotification(dupNotice)
        assertEquals(1, coordinator.activeAlertToasts.value.size)
        assertEquals(1, soundedRecords.size)

        // Tapping toast to open drawer dismisses toast without marking read yet.
        coordinator.dismissAlertToast("group_notice_1", markRead = false)
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())
        assertTrue(markedRead.isEmpty())

        // Under DND, incoming group notices are suppressed from floating toasts and sound.
        dnd = true
        now += 5_000L
        val noticeUnderDnd = notice1.copy(id = "group_notice_2", title = "Quiet Announcement")
        coordinator.onLiveNotification(noticeUnderDnd)
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())
        assertEquals(1, soundedRecords.size)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun friendPresenceRoutesToToastRespectsDndCapCoalescingAndAutoDismiss() = runTest {
        var dnd = false
        var now = 20_000L
        val soundedRecords = mutableListOf<NotificationRecord>()
        val markedRead = mutableListOf<String>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { dnd },
            onPlayAlertSound = { soundedRecords.add(it) },
            onMarkNotificationRead = { markedRead.add(it) },
            clockMs = { now },
            toastAutoDismissMs = 80L,
        )

        fun presenceRecord(
            id: String,
            senderId: String,
            name: String,
            online: Boolean,
        ) = NotificationRecord(
            id = id,
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.FRIEND_PRESENCE,
            title = name,
            body = if (online) "is now online" else "went offline",
            timestampMs = now,
            status = NotificationStatus.UNREAD,
            senderId = senderId,
            senderName = name,
            referenceId = if (online) {
                NotificationRecord.FRIEND_PRESENCE_ONLINE
            } else {
                NotificationRecord.FRIEND_PRESENCE_OFFLINE
            },
        )

        val mayaOnline = presenceRecord(
            id = "fp_maya_on",
            senderId = "00000000-0000-0000-0000-000000000001",
            name = "Maya Lin",
            online = true,
        )
        coordinator.onLiveNotification(mayaOnline)
        assertEquals(listOf(mayaOnline), coordinator.activeAlertToasts.value)
        assertEquals(1, soundedRecords.size)

        // Rapid offline flap for the same friend within 3s coalesces instead of duplicating toast.
        now += 1_000L
        val mayaOfflineFlap = presenceRecord(
            id = "fp_maya_off_flap",
            senderId = "00000000-0000-0000-0000-000000000001",
            name = "Maya Lin",
            online = false,
        )
        coordinator.onLiveNotification(mayaOfflineFlap)
        assertEquals(listOf("fp_maya_on"), coordinator.activeAlertToasts.value.map { it.id })
        assertEquals(1, soundedRecords.size)

        // Distinct friends stack up to 2 visible toasts and evict the oldest on a 3rd.
        val devonOffline = presenceRecord(
            id = "fp_devon_off",
            senderId = "00000000-0000-0000-0000-000000000002",
            name = "Devon Thorne",
            online = false,
        )
        val ariaOnline = presenceRecord(
            id = "fp_aria_on",
            senderId = "00000000-0000-0000-0000-000000000003",
            name = "Aria Vance",
            online = true,
        )
        coordinator.onLiveNotification(devonOffline)
        assertEquals(listOf("fp_maya_on", "fp_devon_off"), coordinator.activeAlertToasts.value.map { it.id })

        coordinator.onLiveNotification(ariaOnline)
        assertEquals(listOf("fp_devon_off", "fp_aria_on"), coordinator.activeAlertToasts.value.map { it.id })

        // Advance virtual time for auto-dismiss timer to clear remaining presence toasts.
        advanceTimeBy(80L)
        runCurrent()
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())
        assertTrue(markedRead.isEmpty())

        // After 3s coalesce window elapses, Maya's offline update is shown when DND is off,
        // and suppressed when DND is on.
        now += 3_100L
        dnd = true
        coordinator.onLiveNotification(
            presenceRecord(
                id = "fp_maya_dnd",
                senderId = "00000000-0000-0000-0000-000000000001",
                name = "Maya Lin",
                online = false,
            ),
        )
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())

        dnd = false
        val mayaOfflineAfterWindow = presenceRecord(
            id = "fp_maya_off_after",
            senderId = "00000000-0000-0000-0000-000000000001",
            name = "Maya Lin",
            online = false,
        )
        coordinator.onLiveNotification(mayaOfflineAfterWindow)
        assertEquals(listOf(mayaOfflineAfterWindow), coordinator.activeAlertToasts.value)

        coordinator.reset()
    }

    @Test
    fun identicalWordingFromDifferentGroupsDoesNotCoalesceOrShareMarkRead() = runTest {
        var now = 40_000L
        val markedRead = mutableListOf<String>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { false },
            onPlayAlertSound = {},
            onMarkNotificationRead = { markedRead.add(it) },
            clockMs = { now },
            toastAutoDismissMs = 5_000L,
        )

        fun groupNotice(id: String, groupId: String) = NotificationRecord(
            id = id,
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.GROUP_NOTICE,
            title = "Gallery Opening",
            subtitle = "From Aria Vance",
            body = "Join us tonight!",
            timestampMs = now,
            status = NotificationStatus.UNREAD,
            groupId = groupId,
        )

        coordinator.onLiveNotification(groupNotice("gn_a", "group-a"))
        now += 500L
        coordinator.onLiveNotification(groupNotice("gn_b", "group-b"))
        assertEquals(
            listOf("gn_a", "gn_b"),
            coordinator.activeAlertToasts.value.map { it.id },
        )

        coordinator.dismissAlertToast("gn_a")
        assertEquals(listOf("gn_a"), markedRead)
        assertEquals(listOf("gn_b"), coordinator.activeAlertToasts.value.map { it.id })
    }

    @Test
    fun duplicateAfterDismissWithinCoalesceWindowIsPresentedAgain() = runTest {
        var now = 50_000L
        val soundedRecords = mutableListOf<NotificationRecord>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { false },
            onPlayAlertSound = { soundedRecords.add(it) },
            onMarkNotificationRead = {},
            clockMs = { now },
            toastAutoDismissMs = 5_000L,
        )

        coordinator.onLiveNotification(alertRecord(id = "a1", body = "Restart in 5 minutes"))
        coordinator.dismissAlertToast("a1")
        assertTrue(coordinator.activeAlertToasts.value.isEmpty())

        // Same wording again inside the 3s window, but nothing matching is on screen:
        // the live record must be presented, not swallowed by the coalesce window.
        now += 1_000L
        coordinator.onLiveNotification(alertRecord(id = "a2", body = "Restart in 5 minutes"))
        assertEquals(listOf("a2"), coordinator.activeAlertToasts.value.map { it.id })
        assertEquals(2, soundedRecords.size)
    }

    @Test
    fun rlvaOnlyPolicyRedactsNamesAndSlurlsWithoutSuppressingUnrelatedAlertTextOrSounds() = runTest {
        var privacyShieldActive = false
        var policy = NotificationPrivacyPolicy(hideNames = true, hideLocation = false)
        val soundedRecords = mutableListOf<NotificationRecord>()
        val coordinator = NotificationPresentationCoordinator(
            scope = backgroundScope,
            isDoNotDisturb = { false },
            onPlayAlertSound = { soundedRecords.add(it) },
            onMarkNotificationRead = {},
            toastAutoDismissMs = 5_000L,
            isPrivacyShieldActive = { privacyShieldActive },
            notificationPrivacyPolicy = { policy },
        )

        val friendOnline = NotificationRecord(
            id = "fp_rlva_1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.FRIEND_PRESENCE,
            title = "Maya Lin",
            body = "is now online",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            senderId = "00000000-0000-0000-0000-000000000001",
            senderName = "Maya Lin",
            referenceId = NotificationRecord.FRIEND_PRESENCE_ONLINE,
        )
        coordinator.onLiveNotification(friendOnline)

        val presentedFriend = coordinator.activeAlertToasts.value.single()
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME, presentedFriend.title)
        assertEquals("is now online", presentedFriend.body)
        assertNull(presentedFriend.senderId)
        assertNull(presentedFriend.senderName)
        assertEquals(1, soundedRecords.size)

        // Unrelated simulator alert retains its normal text and sound under RLVa without Privacy Shield.
        val unrelatedAlert = alertRecord(id = "sim_plain", body = "Region restart in 5 minutes")
        coordinator.onLiveNotification(unrelatedAlert)
        val presentedUnrelated = coordinator.activeAlertToasts.value.last()
        assertEquals("Simulator Alert", presentedUnrelated.title)
        assertEquals("Region restart in 5 minutes", presentedUnrelated.body)
        assertEquals(2, soundedRecords.size)

        // Under @showloc=n only, SLURLs are redacted while sound still plays.
        coordinator.reset()
        policy = NotificationPrivacyPolicy(hideNames = false, hideLocation = true)
        val slurlAlert = alertRecord(
            id = "sim_slurl",
            body = "Teleport to secondlife://Secret%20Sim/128/128/25",
        )
        coordinator.onLiveNotification(slurlAlert)
        val presentedSlurl = coordinator.activeAlertToasts.value.single()
        assertEquals("Simulator Alert", presentedSlurl.title)
        assertEquals("Teleport to Location Hidden", presentedSlurl.body)
        assertEquals(3, soundedRecords.size)

        // When Privacy Shield is active, full Privacy Shield copy and sound suppression still apply.
        coordinator.reset()
        privacyShieldActive = true
        policy = NotificationPrivacyPolicy(hideNames = true, hideLocation = true)
        coordinator.onLiveNotification(alertRecord(id = "sim_shield", body = "Secret alert text"))
        val presentedShield = coordinator.activeAlertToasts.value.single()
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_NOTIFICATION_TITLE, presentedShield.title)
        assertEquals(PrivacyShieldPolicy.DEFAULT_REDACTED_NOTIFICATION_BODY, presentedShield.body)
        assertEquals(3, soundedRecords.size)
    }
}

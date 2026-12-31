package app.linkpoint.viewer

import android.os.Build
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.ui.evaluateOsNotificationsEnabled
import app.linkpoint.viewer.ui.notificationIdentityUuid
import app.linkpoint.viewer.ui.shouldOpenNotificationSettingsAfterDenial
import app.linkpoint.viewer.ui.shouldRequestRuntimeNotificationPermission
import app.linkpoint.viewer.voice.VoiceCallNotifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class NotificationPermissionAndMissedVoiceCallTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun `shouldAutoRequestNotificationPermission prompts only once on Android 13+ when not granted`() {
        assertFalse(
            shouldAutoRequestNotificationPermission(
                sdkInt = Build.VERSION_CODES.S_V2,
                isGranted = false,
                alreadyRequested = false,
            ),
        )
        assertTrue(
            shouldAutoRequestNotificationPermission(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                isGranted = false,
                alreadyRequested = false,
            ),
        )
        assertFalse(
            shouldAutoRequestNotificationPermission(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                isGranted = false,
                alreadyRequested = true,
            ),
        )
        assertFalse(
            shouldAutoRequestNotificationPermission(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                isGranted = true,
                alreadyRequested = false,
            ),
        )
    }

    @Test
    fun `evaluateOsNotificationsEnabled checks both POST_NOTIFICATIONS on API 33+ and areNotificationsEnabled`() {
        assertTrue(
            evaluateOsNotificationsEnabled(
                sdkInt = Build.VERSION_CODES.S_V2,
                postNotificationsGranted = false,
                areNotificationsEnabled = true,
            ),
        )
        assertFalse(
            evaluateOsNotificationsEnabled(
                sdkInt = Build.VERSION_CODES.S_V2,
                postNotificationsGranted = true,
                areNotificationsEnabled = false,
            ),
        )
        assertTrue(
            evaluateOsNotificationsEnabled(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                postNotificationsGranted = true,
                areNotificationsEnabled = true,
            ),
        )
        assertFalse(
            evaluateOsNotificationsEnabled(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                postNotificationsGranted = false,
                areNotificationsEnabled = true,
            ),
        )
        assertFalse(
            evaluateOsNotificationsEnabled(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                postNotificationsGranted = true,
                areNotificationsEnabled = false,
            ),
        )
    }

    @Test
    fun `shouldRequestRuntimeNotificationPermission launches POST_NOTIFICATIONS whenever ungranted on Android 13+`() {
        assertFalse(
            shouldRequestRuntimeNotificationPermission(
                sdkInt = Build.VERSION_CODES.S_V2,
                postNotificationsGranted = false,
            ),
        )
        assertTrue(
            shouldRequestRuntimeNotificationPermission(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                postNotificationsGranted = false,
            ),
        )
        assertFalse(
            shouldRequestRuntimeNotificationPermission(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                postNotificationsGranted = true,
            ),
        )
    }

    @Test
    fun `shouldOpenNotificationSettingsAfterDenial opens settings only on Android 13+ permanent denial`() {
        assertFalse(
            shouldOpenNotificationSettingsAfterDenial(
                sdkInt = Build.VERSION_CODES.S_V2,
                granted = false,
                shouldShowRationale = false,
            ),
        )
        assertFalse(
            shouldOpenNotificationSettingsAfterDenial(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                granted = true,
                shouldShowRationale = false,
            ),
        )
        assertFalse(
            shouldOpenNotificationSettingsAfterDenial(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                granted = false,
                shouldShowRationale = true,
            ),
        )
        assertTrue(
            shouldOpenNotificationSettingsAfterDenial(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                granted = false,
                shouldShowRationale = false,
            ),
        )
    }

    @Test
    fun `DND guards suppress incoming and missed voice call Android notifications`() {
        val call = IncomingVoiceCall(
            callId = "call-1",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "Alice",
        )
        assertTrue(shouldShowIncomingVoiceCallNotification(call, doNotDisturb = false))
        assertFalse(shouldShowIncomingVoiceCallNotification(call, doNotDisturb = true))
        assertFalse(shouldShowIncomingVoiceCallNotification(null, doNotDisturb = false))
        assertFalse(shouldShowIncomingVoiceCallNotification(null, doNotDisturb = true))

        assertTrue(
            shouldPostMissedVoiceCallNotification(
                doNotDisturb = false,
                notifyMissedVoiceCalls = true,
                appInForeground = false,
            ),
        )
        assertFalse(
            shouldPostMissedVoiceCallNotification(
                doNotDisturb = true,
                notifyMissedVoiceCalls = true,
                appInForeground = false,
            ),
        )
        assertFalse(
            shouldPostMissedVoiceCallNotification(
                doNotDisturb = false,
                notifyMissedVoiceCalls = false,
                appInForeground = false,
            ),
        )
        assertFalse(
            shouldPostMissedVoiceCallNotification(
                doNotDisturb = false,
                notifyMissedVoiceCalls = true,
                appInForeground = true,
            ),
        )
        assertFalse(
            shouldPostMissedVoiceCallNotification(
                doNotDisturb = true,
                notifyMissedVoiceCalls = false,
                appInForeground = true,
            ),
        )
    }

    @Test
    fun `VIP caller breaks through DND for direct P2P incoming and missed calls but group and non-VIP calls remain suppressed`() {
        val vipId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val vipIds = setOf(vipId)

        val vipP2pCall = IncomingVoiceCall(
            callId = "call-vip-p2p",
            sessionId = UUID.randomUUID(),
            callerId = vipId,
            callerName = "VIP Alice",
            isGroupCall = false,
        )
        val nonVipP2pCall = IncomingVoiceCall(
            callId = "call-non-vip-p2p",
            sessionId = UUID.randomUUID(),
            callerId = otherId,
            callerName = "Bob",
            isGroupCall = false,
        )
        val vipGroupCall = IncomingVoiceCall(
            callId = "call-vip-group",
            sessionId = UUID.randomUUID(),
            callerId = vipId,
            callerName = "VIP Alice",
            sessionName = "VIP Group",
            isGroupCall = true,
        )
        val nullCallerCall = IncomingVoiceCall(
            callId = "call-null-caller",
            sessionId = UUID.randomUUID(),
            callerId = null,
            callerName = "Unknown",
            isGroupCall = false,
        )

        assertTrue(isVipIncomingVoiceCall(vipP2pCall, vipIds))
        assertFalse(isVipIncomingVoiceCall(nonVipP2pCall, vipIds))
        assertFalse(isVipIncomingVoiceCall(vipGroupCall, vipIds))
        assertFalse(isVipIncomingVoiceCall(nullCallerCall, vipIds))
        assertFalse(isVipIncomingVoiceCall(null, vipIds))

        // Direct P2P VIP call breaks through DND.
        assertTrue(
            shouldShowIncomingVoiceCallNotification(
                incoming = vipP2pCall,
                doNotDisturb = true,
                isVipCaller = isVipIncomingVoiceCall(vipP2pCall, vipIds),
            ),
        )
        // Non-VIP and group calls remain suppressed under DND even if isVipCaller were passed true for group.
        assertFalse(
            shouldShowIncomingVoiceCallNotification(
                incoming = nonVipP2pCall,
                doNotDisturb = true,
                isVipCaller = isVipIncomingVoiceCall(nonVipP2pCall, vipIds),
            ),
        )
        assertFalse(
            shouldShowIncomingVoiceCallNotification(
                incoming = vipGroupCall,
                doNotDisturb = true,
                isVipCaller = true,
            ),
        )
        assertFalse(
            shouldShowIncomingVoiceCallNotification(
                incoming = null,
                doNotDisturb = true,
                isVipCaller = true,
            ),
        )

        // Missed call from VIP breaks through DND when backgrounded and missed-call alerts are enabled.
        assertTrue(
            shouldPostMissedVoiceCallNotification(
                doNotDisturb = true,
                notifyMissedVoiceCalls = true,
                appInForeground = false,
                isVipCaller = true,
            ),
        )
        // Still respects missed-call toggle and foreground suppression for VIP callers.
        assertFalse(
            shouldPostMissedVoiceCallNotification(
                doNotDisturb = true,
                notifyMissedVoiceCalls = false,
                appInForeground = false,
                isVipCaller = true,
            ),
        )
        assertFalse(
            shouldPostMissedVoiceCallNotification(
                doNotDisturb = true,
                notifyMissedVoiceCalls = true,
                appInForeground = true,
                isVipCaller = true,
            ),
        )
    }

    @Test
    fun `VoiceCallNotifications parses Call Back intent extras and allocates stable missed-call IDs`() {
        val sessionId = UUID.randomUUID()
        val callerId = UUID.randomUUID()

        val p2p = VoiceCallNotifications.parseCallBackRequest(
            sessionIdRaw = sessionId.toString(),
            callerIdRaw = callerId.toString(),
            labelRaw = "Alice Resident",
            isGroupCall = false,
        )
        assertNotNull(p2p)
        assertEquals(sessionId, p2p!!.sessionId)
        assertEquals(callerId, p2p.callerId)
        assertEquals("Alice Resident", p2p.label)
        assertFalse(p2p.isGroupCall)

        val group = VoiceCallNotifications.parseCallBackRequest(
            sessionIdRaw = sessionId.toString(),
            callerIdRaw = null,
            labelRaw = "  ",
            isGroupCall = true,
            defaultLabel = "Llamada de voz",
        )
        assertNotNull(group)
        assertEquals(sessionId, group!!.sessionId)
        assertNull(group.callerId)
        assertEquals("Llamada de voz", group.label)
        assertTrue(group.isGroupCall)

        assertNull(
            VoiceCallNotifications.parseCallBackRequest(
                sessionIdRaw = "not-a-uuid",
                callerIdRaw = null,
                labelRaw = "Alice",
                isGroupCall = false,
            ),
        )

        val notifId = VoiceCallNotifications.missedCallNotificationId(sessionId.toString())
        assertTrue(notifId >= VoiceCallNotifications.NOTIFICATION_ID_MISSED_CALL_BASE)
        assertTrue(notifId < VoiceCallNotifications.NOTIFICATION_ID_MISSED_CALL_BASE + 1000)
        assertEquals(notifId, VoiceCallNotifications.missedCallNotificationId(sessionId.toString()))
    }

    @Test
    fun `source contracts wire permission status, DND voice guard, missed-call persistence, and Call Back`() {
        val mainActivity = loadPackage("app", "app.linkpoint.viewer")
        assertTrue(mainActivity.contains("host.onNotificationPermissionResult(granted)"))
        assertTrue(mainActivity.contains("shouldAutoRequestNotificationPermission("))

        val voiceTrampoline = loadPackage("app", "app.linkpoint.viewer")
        assertTrue(voiceTrampoline.contains("VoiceCallNotifications.ACTION_CALL_BACK_MISSED_CALL"))
        assertTrue(voiceTrampoline.contains("host.callBackMissedVoiceCall("))

        val settingsPanel = loadPackage("feature-settings", "app.linkpoint.viewer.ui")
        assertTrue(settingsPanel.contains("Lifecycle.Event.ON_RESUME"))
        assertTrue(settingsPanel.contains("areNotificationsEnabled()"))
        assertTrue(settingsPanel.contains("settings_notifications_panel_subtitle_blocked"))
        assertTrue(settingsPanel.contains("settings_notifications_blocked_banner"))
        assertTrue(settingsPanel.contains("settings_notifications_enable_button"))
        assertTrue(settingsPanel.contains("Settings.ACTION_APP_NOTIFICATION_SETTINGS"))

        val viewerHost = loadPackage("viewer-host", "app.linkpoint.viewer") + "\n" +
            loadPackage("viewer-host", "app.linkpoint.viewer")
        assertTrue(viewerHost.contains("session.doNotDisturb"))
        assertTrue(viewerHost.contains("shouldPostMissedVoiceCallNotification("))
        assertTrue(viewerHost.contains("session.voice.events.collect"))
        assertTrue(viewerHost.contains("IncomingCallTimedOut"))
        assertTrue(viewerHost.contains("session.recordMissedVoiceCall(call)"))
        assertTrue(viewerHost.contains("VoiceCallNotifications.showMissedCall("))
        assertTrue(viewerHost.contains("session.startVoiceCall("))

        val notifCenter = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(notifCenter.contains("NotificationKind.MISSED_VOICE_CALL"))
        assertTrue(notifCenter.contains("notif_missed_call_callback"))
        assertTrue(notifCenter.contains("host.callBackMissedVoiceCall("))

        val bgNotif = loadPackage("viewer-host", "app.linkpoint.viewer")
        assertTrue(bgNotif.contains("it.kind != NotificationKind.MISSED_VOICE_CALL"))
    }

    @Test
    fun `nil notification sender or session carries no identity`() {
        assertNull(notificationIdentityUuid("00000000-0000-0000-0000-000000000000"))
        assertNull(notificationIdentityUuid(null))
        assertNull(notificationIdentityUuid(""))
        assertNull(notificationIdentityUuid("  "))
        assertNull(notificationIdentityUuid("not-a-uuid"))
    }

    @Test
    fun `real notification id keeps its identity`() {
        assertEquals(
            UUID.fromString("123e4567-e89b-12d3-a456-426614174000"),
            notificationIdentityUuid("123e4567-e89b-12d3-a456-426614174000"),
        )
        assertEquals(UUID(0L, 1L), notificationIdentityUuid("00000000-0000-0000-0000-000000000001"))
    }
}

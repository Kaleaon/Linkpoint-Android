package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.viewer.AlertEventClassifier
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GroupNotificationDecision
import app.linkpoint.viewer.data.GroupNotificationDecisionKind
import app.linkpoint.viewer.data.GroupNotificationSuppressionReason
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.toNotificationChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewerHostDispatchUiSoundSilentPrecedenceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun dispatchUiSoundSuppressesSilentChannelWithoutCustomUuidAndPlaysWithValidCustomUuid() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("dispatch_silent_prec_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        try {
            host.onActivityStarted()
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
            host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    imAndGroupSoundsOn = true,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }

            val recorded = mutableListOf<UiSoundEffect>()
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = UiSoundEffect.IM_RECEIVED,
                play = { playedEffect, _, _, _ ->
                    recorded += playedEffect
                    true
                },
            )
            assertEquals(emptyList<UiSoundEffect>(), recorded)

            val customUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
            host.setAudio { it.withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, customUuid) }
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = UiSoundEffect.IM_RECEIVED,
                play = { playedEffect, _, _, _ ->
                    recorded += playedEffect
                    true
                },
            )
            assertEquals(listOf(UiSoundEffect.IM_RECEIVED), recorded)
        } finally {
            host.close()
        }
    }

    @Test
    fun dispatchUiSoundPlaysCriticalGroupNoticeWhenGroupsMutedOrSilentOrWithinGroupChatCooldown() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("dispatch_critical_notice_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        try {
            host.onActivityStarted()
            val groupId = UUID.randomUUID()
            val notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Builders",
                senderName = "Officer",
                subject = "Urgent Deploy",
                body = "Restarting region",
                timestampMs = 1_000L,
            )
            val criticalClassification = AlertEventClassifier.classifyGroupNotice(
                notice = notice,
                policyDecision = GroupNotificationDecision(
                    kind = GroupNotificationDecisionKind.ALLOW_CRITICAL,
                    reason = GroupNotificationSuppressionReason.NONE,
                    matchedPositiveKeyword = true,
                ),
            )
            assertNotNull(criticalClassification)
            val critical = criticalClassification!!

            // 1. Plays when IM_AND_GROUPS category is muted.
            host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    imAndGroupSoundsOn = false,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }
            val mutedCategoryPlayed = mutableListOf<UiSoundEffect>()
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = critical.soundEffect,
                senderId = critical.senderId,
                respectDoNotDisturb = critical.respectDoNotDisturb,
                bypassSystemDnd = critical.bypassSystemDnd,
                channel = critical.backgroundChannel.toNotificationChannel(),
                cooldownBucket = critical.cooldownBucket,
                play = { effect, _, _, _ ->
                    mutedCategoryPlayed += effect
                    true
                },
            )
            assertEquals(listOf(UiSoundEffect.KEYWORD_ALERT), mutedCategoryPlayed)

            // 2. Plays when GROUP_CHAT notification tone is Silent (while KEYWORD_ALERTS is audible).
            host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    imAndGroupSoundsOn = true,
                    mutedUiSoundEffects = emptySet(),
                    customUiSoundUuids = emptyMap(),
                )
            }
            host.setNotificationTone(BackgroundNotificationChannel.GROUP_CHAT, Prefs.NOTIFICATION_TONE_SILENT)
            host.setNotificationTone(BackgroundNotificationChannel.KEYWORD_ALERTS, null)
            val silentGroupChannelPlayed = mutableListOf<UiSoundEffect>()
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = critical.soundEffect,
                senderId = critical.senderId,
                respectDoNotDisturb = critical.respectDoNotDisturb,
                bypassSystemDnd = critical.bypassSystemDnd,
                channel = critical.backgroundChannel.toNotificationChannel(),
                cooldownBucket = critical.cooldownBucket,
                play = { effect, _, _, _ ->
                    silentGroupChannelPlayed += effect
                    true
                },
            )
            assertEquals(listOf(UiSoundEffect.KEYWORD_ALERT), silentGroupChannelPlayed)

            // 3. Plays immediately within 1,200 ms of a routine group chat chime (isolated cooldown bucket).
            host.setNotificationTone(BackgroundNotificationChannel.GROUP_CHAT, null)
            val routineChat = AlertEventClassifier.classifyGroupChat(
                GroupChatEntry(
                    id = 1L,
                    groupId = groupId,
                    fromId = UUID.randomUUID(),
                    fromName = "Alice",
                    text = "Quick update",
                    timestampMs = 2_000L,
                ),
            )!!
            val burstPlayed = mutableListOf<UiSoundEffect>()
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = routineChat.soundEffect,
                senderId = routineChat.senderId,
                respectDoNotDisturb = routineChat.respectDoNotDisturb,
                bypassSystemDnd = routineChat.bypassSystemDnd,
                channel = routineChat.backgroundChannel.toNotificationChannel(),
                cooldownBucket = routineChat.cooldownBucket,
                play = { effect, _, _, _ ->
                    burstPlayed += effect
                    true
                },
            )
            host.dispatchUiSound(
                effect = critical.soundEffect,
                senderId = critical.senderId,
                respectDoNotDisturb = critical.respectDoNotDisturb,
                bypassSystemDnd = critical.bypassSystemDnd,
                channel = critical.backgroundChannel.toNotificationChannel(),
                cooldownBucket = critical.cooldownBucket,
                play = { effect, _, _, _ ->
                    burstPlayed += effect
                    true
                },
            )
            assertEquals(listOf(UiSoundEffect.GROUP_CHAT_MESSAGE, UiSoundEffect.KEYWORD_ALERT), burstPlayed)
        } finally {
            host.close()
        }
    }
}

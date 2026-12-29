package app.linkpoint.viewer.audio

import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class UiSoundRowEffectiveStateTest {

    private val validUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")

    @Test
    fun masterUiOffDisablesParentAndPreviewIncludingKeywordAlert() {
        val settings = AudioSettings(
            uiSoundsOn = false,
            worldEventSoundsOn = true,
        )

        for (effect in listOf(UiSoundEffect.CHAT_MESSAGE, UiSoundEffect.KEYWORD_ALERT, UiSoundEffect.IM_RECEIVED)) {
            val state = UiSoundRowEffectiveState.resolve(
                effect = effect,
                settings = settings,
                notificationToneUri = null,
            )
            assertFalse("Expected parentEnabled=false for $effect", state.parentEnabled)
            assertTrue(state.perEventEnabled)
            assertEquals(UiSoundEffectiveSource.PARENT_MUTED, state.source)
            assertFalse(state.canPlayForeground)
            assertFalse(state.canPreview)
        }
    }

    @Test
    fun keywordAlertRemainsParentEnabledWhenWorldEventsCategoryIsOff() {
        val settings = AudioSettings(
            uiSoundsOn = true,
            worldEventSoundsOn = false,
        )

        val keywordState = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.KEYWORD_ALERT,
            settings = settings,
            notificationToneUri = null,
        )
        assertTrue(keywordState.parentEnabled)
        assertTrue(keywordState.perEventEnabled)
        assertEquals(UiSoundEffectiveSource.DEFAULT_CHIME, keywordState.source)
        assertTrue(keywordState.canPlayForeground)
        assertTrue(keywordState.canPreview)

        val teleportState = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.TELEPORT,
            settings = settings,
            notificationToneUri = null,
        )
        assertFalse(teleportState.parentEnabled)
        assertEquals(UiSoundEffectiveSource.PARENT_MUTED, teleportState.source)
        assertFalse(teleportState.canPlayForeground)
        assertFalse(teleportState.canPreview)
    }

    @Test
    fun perEventMuteOverridesSourceAndDisablesPreviewWhileKeepingSwitchEnabled() {
        val settings = AudioSettings(
            uiSoundsOn = true,
            worldEventSoundsOn = false,
        ).withEffectMuted(UiSoundEffect.KEYWORD_ALERT, true)
            .withCustomSoundUuid(UiSoundEffect.KEYWORD_ALERT, validUuid)

        val state = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.KEYWORD_ALERT,
            settings = settings,
            notificationToneUri = Prefs.NOTIFICATION_TONE_SILENT,
        )
        assertTrue(state.parentEnabled)
        assertFalse(state.perEventEnabled)
        assertEquals(UiSoundEffectiveSource.EVENT_MUTED, state.source)
        assertFalse(state.canPlayForeground)
        assertFalse(state.canPreview)
    }

    @Test
    fun silentChannelToneSuppressesDefaultChimeWhenNoCustomUuidConfigured() {
        val settings = AudioSettings(uiSoundsOn = true)
        val state = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.IM_RECEIVED,
            settings = settings,
            notificationToneUri = Prefs.NOTIFICATION_TONE_SILENT,
        )

        assertTrue(state.parentEnabled)
        assertTrue(state.perEventEnabled)
        assertNull(state.customSoundUuid)
        assertTrue(state.isChannelToneSilent)
        assertFalse(state.hasCustomAndroidTone)
        assertTrue(state.isSuppressedBySilentChannelTone)
        assertEquals(UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE, state.source)
        assertFalse(state.canPlayForeground)
        assertFalse(state.canPreview)
    }

    @Test
    fun validCustomUuidOverridesSilentAndroidNotificationTone() {
        val settings = AudioSettings(uiSoundsOn = true)
            .withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, validUuid)
        val state = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.IM_RECEIVED,
            settings = settings,
            notificationToneUri = Prefs.NOTIFICATION_TONE_SILENT,
        )

        assertTrue(state.parentEnabled)
        assertTrue(state.perEventEnabled)
        assertEquals(validUuid, state.customSoundUuid)
        assertTrue(state.isChannelToneSilent)
        assertFalse(state.hasCustomAndroidTone)
        assertFalse(state.isSuppressedBySilentChannelTone)
        assertEquals(UiSoundEffectiveSource.CUSTOM_SL_SOUND, state.source)
        assertTrue(state.canPlayForeground)
        assertTrue(state.canPreview)
    }

    @Test
    fun customAndroidToneResolvesWhenNonSilentAndNoCustomUuid() {
        val toneUri = "content://media/internal/audio/media/42"
        val settings = AudioSettings(uiSoundsOn = true)
        val state = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.CHAT_MESSAGE,
            settings = settings,
            notificationToneUri = "  $toneUri  ",
        )

        assertEquals(toneUri, state.normalizedNotificationToneUri)
        assertFalse(state.isChannelToneSilent)
        assertTrue(state.hasCustomAndroidTone)
        assertFalse(state.isSuppressedBySilentChannelTone)
        assertEquals(UiSoundEffectiveSource.ANDROID_TONE, state.source)
        assertTrue(state.canPlayForeground)
        assertTrue(state.canPreview)
    }

    @Test
    fun mapOverloadResolvesMappedChannelAndHonorsChannelOverride() {
        val settings = AudioSettings(uiSoundsOn = true)
        val tones = mapOf(
            BackgroundNotificationChannel.PRIVATE_IM to Prefs.NOTIFICATION_TONE_SILENT,
            BackgroundNotificationChannel.VIP_FRIEND_IM to "content://media/internal/audio/media/99",
        )

        val defaultMapped = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.IM_RECEIVED,
            settings = settings,
            notificationToneUris = tones,
        )
        assertEquals(UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE, defaultMapped.source)
        assertTrue(defaultMapped.isSuppressedBySilentChannelTone)

        val vipOverride = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.IM_RECEIVED,
            settings = settings,
            notificationToneUris = tones,
            channelOverride = BackgroundNotificationChannel.VIP_FRIEND_IM,
        )
        assertEquals(UiSoundEffectiveSource.ANDROID_TONE, vipOverride.source)
        assertFalse(vipOverride.isSuppressedBySilentChannelTone)
        assertTrue(vipOverride.canPlayForeground)
    }
}

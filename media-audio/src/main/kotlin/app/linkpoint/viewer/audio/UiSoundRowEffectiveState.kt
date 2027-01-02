package app.linkpoint.viewer.audio

import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.data.Prefs
import java.util.UUID

/** Resolved playback source or suppression reason for a UI sound event row or preview control. */
enum class UiSoundEffectiveSource {
    PARENT_MUTED,
    EVENT_MUTED,
    CUSTOM_SL_SOUND,
    SILENT_NOTIFICATION_TONE,
    ANDROID_TONE,
    DEFAULT_CHIME,
}

/**
 * Pure-Kotlin resolved state for a [UiSoundEffect] row and its foreground/preview playback gates.
 *
 * Centralizes parent enablement (including the [UiSoundEffect.KEYWORD_ALERT] exemption from
 * [UiSoundCategory.WORLD_EVENTS]) and explicit custom-UUID-over-Silent-notification-tone
 * precedence so Sound Settings UI, Mixer preview chips, [LocalUiSounds], and host dispatchers
 * stay in sync.
 */
data class UiSoundRowEffectiveState(
    val effect: UiSoundEffect,
    val parentEnabled: Boolean,
    val perEventEnabled: Boolean,
    val customSoundUuid: UUID?,
    val normalizedNotificationToneUri: String?,
    val isChannelToneSilent: Boolean,
    val hasCustomAndroidTone: Boolean,
    val isSuppressedBySilentChannelTone: Boolean,
    val source: UiSoundEffectiveSource,
    val canPlayForeground: Boolean,
    val canPreview: Boolean,
) {
    companion object {
        fun resolve(
            effect: UiSoundEffect,
            settings: AudioSettings,
            notificationToneUri: String?,
        ): UiSoundRowEffectiveState {
            val parentEnabled = settings.isEffectParentEnabled(effect)
            val perEventEnabled = effect !in settings.mutedUiSoundEffects
            val customSoundUuid = settings.customSoundUuidFor(effect)
            val normalizedTone = Prefs.normalizeNotificationToneUri(notificationToneUri)
            val isChannelToneSilent = Prefs.isSilentNotificationTone(normalizedTone)
            val hasCustomAndroidTone = normalizedTone != null && !isChannelToneSilent
            val isSuppressedBySilentChannelTone = isChannelToneSilent && customSoundUuid == null
            val source = when {
                !parentEnabled -> UiSoundEffectiveSource.PARENT_MUTED
                !perEventEnabled -> UiSoundEffectiveSource.EVENT_MUTED
                customSoundUuid != null -> UiSoundEffectiveSource.CUSTOM_SL_SOUND
                isChannelToneSilent -> UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE
                hasCustomAndroidTone -> UiSoundEffectiveSource.ANDROID_TONE
                else -> UiSoundEffectiveSource.DEFAULT_CHIME
            }
            val canPlayForeground = parentEnabled && perEventEnabled && !isSuppressedBySilentChannelTone
            return UiSoundRowEffectiveState(
                effect = effect,
                parentEnabled = parentEnabled,
                perEventEnabled = perEventEnabled,
                customSoundUuid = customSoundUuid,
                normalizedNotificationToneUri = normalizedTone,
                isChannelToneSilent = isChannelToneSilent,
                hasCustomAndroidTone = hasCustomAndroidTone,
                isSuppressedBySilentChannelTone = isSuppressedBySilentChannelTone,
                source = source,
                canPlayForeground = canPlayForeground,
                canPreview = canPlayForeground,
            )
        }

        fun resolve(
            effect: UiSoundEffect,
            settings: AudioSettings,
            notificationToneUris: Map<BackgroundNotificationChannel, String?>,
            channelOverride: BackgroundNotificationChannel? = null,
        ): UiSoundRowEffectiveState = resolve(
            effect = effect,
            settings = settings,
            channelOverride = channelOverride,
            notificationToneProvider = { notificationToneUris[it] },
        )

        fun resolve(
            effect: UiSoundEffect,
            settings: AudioSettings,
            channelOverride: BackgroundNotificationChannel? = null,
            notificationToneProvider: (BackgroundNotificationChannel) -> String?,
        ): UiSoundRowEffectiveState {
            val effectiveChannel = channelOverride ?: LocalUiSoundSynthesizer.notificationChannelFor(effect)
            val channelToneUri = effectiveChannel?.let(notificationToneProvider)
            return resolve(
                effect = effect,
                settings = settings,
                notificationToneUri = channelToneUri,
            )
        }
    }
}

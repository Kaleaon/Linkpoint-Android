package app.linkpoint.viewer.audio

import app.linkpoint.core.audio.SpatialAudioConfig
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.audioDopplerFactor
import app.linkpoint.viewer.data.audioRolloffFactor
import app.linkpoint.viewer.data.audioUnderwaterRolloffFactor
import app.linkpoint.viewer.data.chatTypingSoundOn
import app.linkpoint.viewer.data.damageAlertSoundOn
import app.linkpoint.viewer.data.earsAtCamera
import app.linkpoint.viewer.data.environmentAcousticsEnabled
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.headTrackedSpatialAudio
import app.linkpoint.viewer.data.healthReductionThreshold
import app.linkpoint.viewer.data.loadUiSoundCustomUuids
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.masterVolume
import app.linkpoint.viewer.data.mediaFilterEnabled
import app.linkpoint.viewer.data.mediaOn
import app.linkpoint.viewer.data.mediaVolume
import app.linkpoint.viewer.data.migrateLegacyImUiSoundSettingsOnce
import app.linkpoint.viewer.data.musicOn
import app.linkpoint.viewer.data.musicVolume
import app.linkpoint.viewer.data.muteWhenMinimized
import app.linkpoint.viewer.data.radarAlertSound
import app.linkpoint.viewer.data.sleepTimerDefaultMinutes
import app.linkpoint.viewer.data.sleepTimerFadeSeconds
import app.linkpoint.viewer.data.sleepTimerPostFadeAction
import app.linkpoint.viewer.data.soundOn
import app.linkpoint.viewer.data.soundRadarMode
import app.linkpoint.viewer.data.soundVolume
import app.linkpoint.viewer.data.spokenReadoutEnabled
import app.linkpoint.viewer.data.spokenReadoutGroupChat
import app.linkpoint.viewer.data.spokenReadoutHeadsetOnly
import app.linkpoint.viewer.data.spokenReadoutLocalChat
import app.linkpoint.viewer.data.spokenReadoutPrivateIm
import app.linkpoint.viewer.data.spokenReadoutRadarAlerts
import app.linkpoint.viewer.data.spokenReadoutRate
import app.linkpoint.viewer.data.spokenReadoutScriptDialogs
import app.linkpoint.viewer.data.spokenReadoutVolume
import app.linkpoint.viewer.data.uiInteractionSoundsOn
import app.linkpoint.viewer.data.uiPackAudioThemeEnabled
import app.linkpoint.viewer.data.uiSoundMoneyThreshold
import app.linkpoint.viewer.data.uiSoundMutedEventNames
import app.linkpoint.viewer.data.uiSoundsCameraAndUiOn
import app.linkpoint.viewer.data.uiSoundsChatOn
import app.linkpoint.viewer.data.uiSoundsImAndGroupsOn
import app.linkpoint.viewer.data.uiSoundsInventoryAndCommerceOn
import app.linkpoint.viewer.data.uiSoundsOn
import app.linkpoint.viewer.data.uiSoundsVolume
import app.linkpoint.viewer.data.uiSoundsWorldEventsOn
import java.util.UUID

/** Logical channels that can be individually enabled or muted for commute spoken readout. */
enum class SpokenReadoutChannel {
    LOCAL_CHAT,
    PRIVATE_IM,
    GROUP_CHAT,
    RADAR_ALERTS,
    SCRIPT_DIALOGS,
}

/**
 * Full Second Life-style audio mixer settings: world master gain/mute (3D in-world object sounds
 * with Ears at Camera vs Avatar, parcel music stream, and parcel media) plus an independent local
 * UI & feedback sound bus and commute spoken readout bus.
 */
data class AudioSettings(
    val masterMuted: Boolean = false,
    val masterVolume: Float = 1.0f,
    val muteWhenMinimized: Boolean = true,
    val soundOn: Boolean = true,
    val soundVolume: Float = 0.8f,
    val musicOn: Boolean = true,
    val musicVolume: Float = 0.6f,
    val mediaOn: Boolean = true,
    val mediaVolume: Float = 0.75f,
    val mediaFilterEnabled: Boolean = false,
    val uiSoundsOn: Boolean = true,
    val uiSoundsVolume: Float = 0.7f,
    val chatSoundsOn: Boolean = true,
    val imAndGroupSoundsOn: Boolean = true,
    val inventoryAndCommerceSoundsOn: Boolean = true,
    val worldEventSoundsOn: Boolean = true,
    val healthReductionThreshold: Float = DEFAULT_HEALTH_REDUCTION_THRESHOLD,
    val cameraAndUiSoundsOn: Boolean = true,
    val mutedUiSoundEffects: Set<UiSoundEffect> = emptySet(),
    val customUiSoundUuids: Map<UiSoundEffect, UUID> = emptyMap(),
    val moneyChangeSoundThreshold: Int = DEFAULT_MONEY_CHANGE_SOUND_THRESHOLD,
    val uiInteractionSoundsOn: Boolean = true,
    val uiPackAudioThemeEnabled: Boolean = true,
    val earsAtCamera: Boolean = true,
    val headTrackedSpatialAudio: Boolean = true,
    val environmentAcousticsEnabled: Boolean = true,
    val rolloffFactor: Float = DEFAULT_ROLLOFF_FACTOR,
    val underwaterRolloffFactor: Float = DEFAULT_UNDERWATER_ROLLOFF_FACTOR,
    val dopplerFactor: Float = DEFAULT_DOPPLER_FACTOR,
    val soundRadarMode: SoundRadarMode = SoundRadarMode.AUTO_WHEN_MUTED,
    val spokenReadoutEnabled: Boolean = false,
    val spokenReadoutVolume: Float = 0.85f,
    val spokenReadoutRate: Float = 1.0f,
    val spokenReadoutHeadsetOnly: Boolean = true,
    val spokenReadoutLocalChat: Boolean = true,
    val spokenReadoutPrivateIm: Boolean = true,
    val spokenReadoutGroupChat: Boolean = false,
    val spokenReadoutRadarAlerts: Boolean = true,
    val spokenReadoutScriptDialogs: Boolean = true,
    val sleepTimerDefaultMinutes: Int = DEFAULT_SLEEP_TIMER_MINUTES,
    val sleepTimerFadeSeconds: Int = DEFAULT_SLEEP_TIMER_FADE_SECONDS,
    val sleepTimerPostFadeAction: SleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
) {
    val effectiveSoundOn: Boolean get() = !masterMuted && soundOn
    val effectiveSoundVolume: Float get() = if (effectiveSoundOn) (masterVolume * soundVolume).coerceIn(0f, 1f) else 0f

    /** True when local viewer audio should be muted because the app is backgrounded. */
    fun isMutedForForegroundState(appInForeground: Boolean): Boolean = !appInForeground && muteWhenMinimized

    val effectiveRolloffFactor: Float
        get() = if (rolloffFactor.isFinite()) rolloffFactor.coerceIn(MIN_ROLLOFF_FACTOR, MAX_ROLLOFF_FACTOR) else DEFAULT_ROLLOFF_FACTOR

    val effectiveUnderwaterRolloffFactor: Float
        get() = if (underwaterRolloffFactor.isFinite()) {
            underwaterRolloffFactor.coerceIn(MIN_UNDERWATER_ROLLOFF_FACTOR, MAX_UNDERWATER_ROLLOFF_FACTOR)
        } else {
            DEFAULT_UNDERWATER_ROLLOFF_FACTOR
        }

    val effectiveDopplerFactor: Float
        get() = if (dopplerFactor.isFinite()) dopplerFactor.coerceIn(MIN_DOPPLER_FACTOR, MAX_DOPPLER_FACTOR) else DEFAULT_DOPPLER_FACTOR

    val spatialAudioConfig: SpatialAudioConfig
        get() = SpatialAudioConfig(
            rolloffFactor = effectiveRolloffFactor,
            underwaterRolloffFactor = effectiveUnderwaterRolloffFactor,
            dopplerFactor = effectiveDopplerFactor,
        )

    /** True when the peripheral 3D HUD sound/voice radar should be active for the current mute state. */
    val isSoundRadarActive: Boolean
        get() = when (soundRadarMode) {
            SoundRadarMode.OFF -> false
            SoundRadarMode.AUTO_WHEN_MUTED -> !effectiveSoundOn || effectiveSoundVolume <= 0f
            SoundRadarMode.ALWAYS_ON -> true
        }

    val effectiveMusicOn: Boolean get() = !masterMuted && musicOn
    val effectiveMusicVolume: Float get() = if (effectiveMusicOn) (masterVolume * musicVolume).coerceIn(0f, 1f) else 0f

    val effectiveMediaOn: Boolean get() = !masterMuted && mediaOn
    val effectiveMediaVolume: Float get() = if (effectiveMediaOn) (masterVolume * mediaVolume).coerceIn(0f, 1f) else 0f

    val effectiveUiOn: Boolean get() = uiSoundsOn
    val effectiveUiVolume: Float get() = if (uiSoundsOn) uiSoundsVolume.coerceIn(0f, 1f) else 0f

    val effectiveSpokenReadoutOn: Boolean get() = spokenReadoutEnabled
    val effectiveSpokenReadoutVolume: Float get() = if (effectiveSpokenReadoutOn) spokenReadoutVolume.coerceIn(0f, 1f) else 0f
    val effectiveExplicitBriefingVolume: Float get() = spokenReadoutVolume.coerceIn(0f, 1f)
    val effectiveSpokenReadoutRate: Float
        get() = spokenReadoutRate.coerceIn(MIN_SPOKEN_READOUT_RATE, MAX_SPOKEN_READOUT_RATE)

    val effectiveSleepTimerDefaultMinutes: Int
        get() = sleepTimerDefaultMinutes.coerceIn(MIN_SLEEP_TIMER_MINUTES, MAX_SLEEP_TIMER_MINUTES)

    val effectiveSleepTimerFadeSeconds: Int
        get() = sleepTimerFadeSeconds.coerceIn(MIN_SLEEP_TIMER_FADE_SECONDS, MAX_SLEEP_TIMER_FADE_SECONDS)

    fun isSpokenReadoutChannelEnabled(channel: SpokenReadoutChannel): Boolean = when (channel) {
        SpokenReadoutChannel.LOCAL_CHAT -> spokenReadoutLocalChat
        SpokenReadoutChannel.PRIVATE_IM -> spokenReadoutPrivateIm
        SpokenReadoutChannel.GROUP_CHAT -> spokenReadoutGroupChat
        SpokenReadoutChannel.RADAR_ALERTS -> spokenReadoutRadarAlerts
        SpokenReadoutChannel.SCRIPT_DIALOGS -> spokenReadoutScriptDialogs
    }

    fun withSpokenReadoutChannelEnabled(
        channel: SpokenReadoutChannel,
        enabled: Boolean,
    ): AudioSettings = when (channel) {
        SpokenReadoutChannel.LOCAL_CHAT -> copy(spokenReadoutLocalChat = enabled)
        SpokenReadoutChannel.PRIVATE_IM -> copy(spokenReadoutPrivateIm = enabled)
        SpokenReadoutChannel.GROUP_CHAT -> copy(spokenReadoutGroupChat = enabled)
        SpokenReadoutChannel.RADAR_ALERTS -> copy(spokenReadoutRadarAlerts = enabled)
        SpokenReadoutChannel.SCRIPT_DIALOGS -> copy(spokenReadoutScriptDialogs = enabled)
    }

    fun isCategoryEnabled(category: UiSoundCategory): Boolean = when (category) {
        UiSoundCategory.CHAT -> chatSoundsOn
        UiSoundCategory.IM_AND_GROUPS -> imAndGroupSoundsOn
        UiSoundCategory.INVENTORY_AND_COMMERCE -> inventoryAndCommerceSoundsOn
        UiSoundCategory.WORLD_EVENTS -> worldEventSoundsOn
        UiSoundCategory.CAMERA_AND_UI -> cameraAndUiSoundsOn
    }

    fun effectiveCategoryVolume(category: UiSoundCategory): Float = if (effectiveUiOn && isCategoryEnabled(category)) effectiveUiVolume else 0f

    fun isEffectParentEnabled(effect: UiSoundEffect): Boolean = effectiveUiOn &&
        (effect == UiSoundEffect.KEYWORD_ALERT || isCategoryEnabled(effect.category))

    fun isEffectEnabled(effect: UiSoundEffect): Boolean = isEffectParentEnabled(effect) &&
        effect !in mutedUiSoundEffects

    fun effectiveEffectVolume(effect: UiSoundEffect): Float = if (isEffectEnabled(effect)) effectiveUiVolume else 0f

    fun withEffectMuted(effect: UiSoundEffect, muted: Boolean): AudioSettings {
        val next = if (muted) mutedUiSoundEffects + effect else mutedUiSoundEffects - effect
        return copy(mutedUiSoundEffects = next)
    }

    fun customSoundUuidFor(effect: UiSoundEffect): UUID? = customUiSoundUuids[effect]?.takeIf(UiSoundUuidValidator::isValidSoundUuid)

    fun withCustomSoundUuid(effect: UiSoundEffect, uuid: UUID?): AudioSettings {
        val next = if (uuid != null && UiSoundUuidValidator.isValidSoundUuid(uuid)) {
            customUiSoundUuids + (effect to uuid)
        } else {
            customUiSoundUuids - effect
        }
        return copy(customUiSoundUuids = next)
    }

    fun withMoneyChangeSoundThreshold(threshold: Int): AudioSettings = copy(
        moneyChangeSoundThreshold = threshold.coerceAtLeast(0),
    )

    fun withCategoryEnabled(category: UiSoundCategory, enabled: Boolean): AudioSettings = when (category) {
        UiSoundCategory.CHAT -> copy(chatSoundsOn = enabled)
        UiSoundCategory.IM_AND_GROUPS -> copy(imAndGroupSoundsOn = enabled)
        UiSoundCategory.INVENTORY_AND_COMMERCE -> copy(inventoryAndCommerceSoundsOn = enabled)
        UiSoundCategory.WORLD_EVENTS -> copy(worldEventSoundsOn = enabled)
        UiSoundCategory.CAMERA_AND_UI -> copy(cameraAndUiSoundsOn = enabled)
    }

    val effectiveUiInteractionOn: Boolean get() = effectiveUiOn && uiInteractionSoundsOn
    val effectiveUiInteractionVolume: Float
        get() = if (effectiveUiInteractionOn) effectiveUiVolume else 0f

    val damageAlertSoundOn: Boolean
        get() = UiSoundEffect.HEALTH_REDUCTION !in mutedUiSoundEffects

    val friendPresenceSoundOn: Boolean
        get() = UiSoundEffect.FRIEND_ONLINE !in mutedUiSoundEffects ||
            UiSoundEffect.FRIEND_OFFLINE !in mutedUiSoundEffects

    val radarAlertSoundOn: Boolean
        get() = UiSoundEffect.RADAR_ALERT !in mutedUiSoundEffects

    val chatTypingSoundOn: Boolean
        get() = UiSoundEffect.CHAT_TYPING !in mutedUiSoundEffects

    val effectiveHealthReductionThreshold: Float
        get() = healthReductionThreshold.coerceIn(MIN_HEALTH_REDUCTION_THRESHOLD, MAX_HEALTH_REDUCTION_THRESHOLD)

    /** True when a health reduction of [dropAmount] points should play [UiSoundEffect.HEALTH_REDUCTION]. */
    fun shouldPlayHealthReductionAlert(dropAmount: Float): Boolean = isEffectEnabled(UiSoundEffect.HEALTH_REDUCTION) &&
        dropAmount.isFinite() &&
        dropAmount >= effectiveHealthReductionThreshold

    companion object {
        const val MIN_ROLLOFF_FACTOR: Float = SpatialAudioConfig.MIN_ROLLOFF_FACTOR
        const val MAX_ROLLOFF_FACTOR: Float = SpatialAudioConfig.MAX_ROLLOFF_FACTOR
        const val DEFAULT_ROLLOFF_FACTOR: Float = SpatialAudioConfig.DEFAULT_ROLLOFF_FACTOR
        const val MIN_UNDERWATER_ROLLOFF_FACTOR: Float = SpatialAudioConfig.MIN_UNDERWATER_ROLLOFF_FACTOR
        const val MAX_UNDERWATER_ROLLOFF_FACTOR: Float = SpatialAudioConfig.MAX_UNDERWATER_ROLLOFF_FACTOR
        const val DEFAULT_UNDERWATER_ROLLOFF_FACTOR: Float = SpatialAudioConfig.DEFAULT_UNDERWATER_ROLLOFF_FACTOR
        const val MIN_DOPPLER_FACTOR: Float = SpatialAudioConfig.MIN_DOPPLER_FACTOR
        const val MAX_DOPPLER_FACTOR: Float = SpatialAudioConfig.MAX_DOPPLER_FACTOR
        const val DEFAULT_DOPPLER_FACTOR: Float = SpatialAudioConfig.DEFAULT_DOPPLER_FACTOR
        const val MIN_SPOKEN_READOUT_RATE: Float = 0.5f
        const val MAX_SPOKEN_READOUT_RATE: Float = 2.0f
        const val MIN_HEALTH_REDUCTION_THRESHOLD: Float = 1f
        const val MAX_HEALTH_REDUCTION_THRESHOLD: Float = 100f
        const val DEFAULT_HEALTH_REDUCTION_THRESHOLD: Float = 10f
        const val DEFAULT_MONEY_CHANGE_SOUND_THRESHOLD: Int = 10
        const val MIN_SLEEP_TIMER_MINUTES: Int = 1
        const val MAX_SLEEP_TIMER_MINUTES: Int = 480
        const val DEFAULT_SLEEP_TIMER_MINUTES: Int = 30
        const val MIN_SLEEP_TIMER_FADE_SECONDS: Int = 10
        const val MAX_SLEEP_TIMER_FADE_SECONDS: Int = 120
        const val DEFAULT_SLEEP_TIMER_FADE_SECONDS: Int = 30

        private val LEGACY_IM_SPLIT_EFFECT_NAMES: List<String> = listOf(
            UiSoundEffect.VIP_FRIEND_IM.name,
            UiSoundEffect.GROUP_CHAT_MESSAGE.name,
            UiSoundEffect.CONFERENCE_CHAT_MESSAGE.name,
        )

        fun loadCustomUiSoundUuids(
            p: Prefs,
            gridScope: String = p.activeGridCacheKey,
        ): Map<UiSoundEffect, UUID> = buildMap {
            for ((name, rawUuid) in p.loadUiSoundCustomUuids(gridScope)) {
                val effect = UiSoundEffect.entries.firstOrNull { it.name == name } ?: continue
                val uuid = UiSoundUuidValidator.parseValidUuidOrNull(rawUuid) ?: continue
                put(effect, uuid)
            }
        }

        fun load(p: Prefs): AudioSettings {
            val _ = p.migrateLegacyImUiSoundSettingsOnce(
                legacyEffectName = UiSoundEffect.IM_RECEIVED.name,
                splitEffectNames = LEGACY_IM_SPLIT_EFFECT_NAMES,
            )
            val mutedUiSoundEffects = p.uiSoundMutedEventNames.mapNotNullTo(LinkedHashSet()) { name ->
                UiSoundEffect.entries.firstOrNull { it.name == name }
            }
            if (!p.damageAlertSoundOn) {
                val _ = mutedUiSoundEffects.add(UiSoundEffect.HEALTH_REDUCTION)
            }
            if (!p.chatTypingSoundOn) {
                val _ = mutedUiSoundEffects.add(UiSoundEffect.CHAT_TYPING)
            }
            if (!p.radarAlertSound) {
                val _ = mutedUiSoundEffects.add(UiSoundEffect.RADAR_ALERT)
            }
            if (!p.friendPresenceSound) {
                val _ = mutedUiSoundEffects.add(UiSoundEffect.FRIEND_ONLINE)
                val _ = mutedUiSoundEffects.add(UiSoundEffect.FRIEND_OFFLINE)
            }
            return AudioSettings(
                masterMuted = p.masterMuted,
                masterVolume = p.masterVolume,
                muteWhenMinimized = p.muteWhenMinimized,
                soundOn = p.soundOn,
                soundVolume = p.soundVolume,
                musicOn = p.musicOn,
                musicVolume = p.musicVolume,
                mediaOn = p.mediaOn,
                mediaVolume = p.mediaVolume,
                mediaFilterEnabled = p.mediaFilterEnabled,
                uiSoundsOn = p.uiSoundsOn,
                uiSoundsVolume = p.uiSoundsVolume,
                chatSoundsOn = p.uiSoundsChatOn,
                imAndGroupSoundsOn = p.uiSoundsImAndGroupsOn,
                inventoryAndCommerceSoundsOn = p.uiSoundsInventoryAndCommerceOn,
                worldEventSoundsOn = p.uiSoundsWorldEventsOn,
                healthReductionThreshold = p.healthReductionThreshold,
                cameraAndUiSoundsOn = p.uiSoundsCameraAndUiOn,
                mutedUiSoundEffects = mutedUiSoundEffects,
                customUiSoundUuids = loadCustomUiSoundUuids(p),
                moneyChangeSoundThreshold = p.uiSoundMoneyThreshold,
                uiInteractionSoundsOn = p.uiInteractionSoundsOn,
                uiPackAudioThemeEnabled = p.uiPackAudioThemeEnabled,
                earsAtCamera = p.earsAtCamera,
                headTrackedSpatialAudio = p.headTrackedSpatialAudio,
                environmentAcousticsEnabled = p.environmentAcousticsEnabled,
                rolloffFactor = p.audioRolloffFactor,
                underwaterRolloffFactor = p.audioUnderwaterRolloffFactor,
                dopplerFactor = p.audioDopplerFactor,
                soundRadarMode = p.soundRadarMode,
                spokenReadoutEnabled = p.spokenReadoutEnabled,
                spokenReadoutVolume = p.spokenReadoutVolume,
                spokenReadoutRate = p.spokenReadoutRate,
                spokenReadoutHeadsetOnly = p.spokenReadoutHeadsetOnly,
                spokenReadoutLocalChat = p.spokenReadoutLocalChat,
                spokenReadoutPrivateIm = p.spokenReadoutPrivateIm,
                spokenReadoutGroupChat = p.spokenReadoutGroupChat,
                spokenReadoutRadarAlerts = p.spokenReadoutRadarAlerts,
                spokenReadoutScriptDialogs = p.spokenReadoutScriptDialogs,
                sleepTimerDefaultMinutes = p.sleepTimerDefaultMinutes,
                sleepTimerFadeSeconds = p.sleepTimerFadeSeconds,
                sleepTimerPostFadeAction = p.sleepTimerPostFadeAction,
            )
        }
    }
}

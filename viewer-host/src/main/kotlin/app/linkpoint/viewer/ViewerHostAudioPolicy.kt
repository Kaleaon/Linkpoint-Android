package app.linkpoint.viewer

import app.linkpoint.viewer.audio.AudioSettings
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
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.masterVolume
import app.linkpoint.viewer.data.mediaFilterEnabled
import app.linkpoint.viewer.data.mediaOn
import app.linkpoint.viewer.data.mediaVolume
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
import app.linkpoint.viewer.data.uiSoundCustomUuids
import app.linkpoint.viewer.data.uiSoundMoneyThreshold
import app.linkpoint.viewer.data.uiSoundMutedEventNames
import app.linkpoint.viewer.data.uiSoundsCameraAndUiOn
import app.linkpoint.viewer.data.uiSoundsChatOn
import app.linkpoint.viewer.data.uiSoundsImAndGroupsOn
import app.linkpoint.viewer.data.uiSoundsInventoryAndCommerceOn
import app.linkpoint.viewer.data.uiSoundsOn
import app.linkpoint.viewer.data.uiSoundsVolume
import app.linkpoint.viewer.data.uiSoundsWorldEventsOn

/**
 * Fans out live [SystemAudioPolicyGate.policyState] updates to all foreground audio controllers so
 * active previews, stereo pan tests, chimes, and spoken readout stop immediately when OS audio
 * policy transitions to Silent, Vibrate, DND, or a non-normal call mode.
 */
fun ViewerHost.notifySystemAudioPolicyChanged() {
    soundController.onSystemAudioPolicyChanged()
    uiSounds.onSystemAudioPolicyChanged()
    notificationTonePreview.onSystemAudioPolicyChanged()
    inventorySoundPreview.onSystemAudioPolicyChanged()
    spokenReadout.onSystemAudioPolicyChanged()
    documentAudioReader.onSystemAudioPolicyChanged()
}

internal fun persistAudioSettingsToPrefs(prefs: Prefs, n: AudioSettings) {
    prefs.masterMuted = n.masterMuted
    prefs.masterVolume = n.masterVolume
    prefs.muteWhenMinimized = n.muteWhenMinimized
    prefs.soundOn = n.soundOn
    prefs.soundVolume = n.soundVolume
    prefs.musicOn = n.musicOn
    prefs.musicVolume = n.musicVolume
    prefs.mediaOn = n.mediaOn
    prefs.mediaVolume = n.mediaVolume
    prefs.mediaFilterEnabled = n.mediaFilterEnabled
    prefs.uiSoundsOn = n.uiSoundsOn
    prefs.uiSoundsVolume = n.uiSoundsVolume
    prefs.uiSoundsChatOn = n.chatSoundsOn
    prefs.uiSoundsImAndGroupsOn = n.imAndGroupSoundsOn
    prefs.uiSoundsInventoryAndCommerceOn = n.inventoryAndCommerceSoundsOn
    prefs.uiSoundsWorldEventsOn = n.worldEventSoundsOn
    prefs.damageAlertSoundOn = n.damageAlertSoundOn
    prefs.chatTypingSoundOn = n.chatTypingSoundOn
    prefs.radarAlertSound = n.radarAlertSoundOn
    prefs.friendPresenceSound = n.friendPresenceSoundOn
    prefs.healthReductionThreshold = n.effectiveHealthReductionThreshold
    prefs.uiSoundsCameraAndUiOn = n.cameraAndUiSoundsOn
    prefs.uiSoundMutedEventNames = n.mutedUiSoundEffects.mapTo(LinkedHashSet()) { it.name }
    prefs.uiSoundCustomUuids = n.customUiSoundUuids.entries.associate { (effect, id) -> effect.name to id.toString() }
    prefs.uiSoundMoneyThreshold = n.moneyChangeSoundThreshold
    prefs.uiInteractionSoundsOn = n.uiInteractionSoundsOn
    prefs.uiPackAudioThemeEnabled = n.uiPackAudioThemeEnabled
    prefs.earsAtCamera = n.earsAtCamera
    prefs.headTrackedSpatialAudio = n.headTrackedSpatialAudio
    prefs.environmentAcousticsEnabled = n.environmentAcousticsEnabled
    prefs.audioRolloffFactor = n.effectiveRolloffFactor
    prefs.audioUnderwaterRolloffFactor = n.effectiveUnderwaterRolloffFactor
    prefs.audioDopplerFactor = n.effectiveDopplerFactor
    prefs.soundRadarMode = n.soundRadarMode
    prefs.spokenReadoutEnabled = n.spokenReadoutEnabled
    prefs.spokenReadoutVolume = n.spokenReadoutVolume
    prefs.spokenReadoutRate = n.spokenReadoutRate
    prefs.spokenReadoutHeadsetOnly = n.spokenReadoutHeadsetOnly
    prefs.spokenReadoutLocalChat = n.spokenReadoutLocalChat
    prefs.spokenReadoutPrivateIm = n.spokenReadoutPrivateIm
    prefs.spokenReadoutGroupChat = n.spokenReadoutGroupChat
    prefs.spokenReadoutRadarAlerts = n.spokenReadoutRadarAlerts
    prefs.spokenReadoutScriptDialogs = n.spokenReadoutScriptDialogs
    prefs.sleepTimerDefaultMinutes = n.effectiveSleepTimerDefaultMinutes
    prefs.sleepTimerFadeSeconds = n.effectiveSleepTimerFadeSeconds
    prefs.sleepTimerPostFadeAction = n.sleepTimerPostFadeAction
}

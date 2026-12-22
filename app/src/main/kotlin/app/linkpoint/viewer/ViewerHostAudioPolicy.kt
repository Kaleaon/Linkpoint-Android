package app.linkpoint.viewer

/**
 * Fans out live [SystemAudioPolicyGate.policyState] updates to all foreground audio controllers so
 * active previews, stereo pan tests, chimes, and spoken readout stop immediately when OS audio
 * policy transitions to Silent, Vibrate, DND, or a non-normal call mode.
 */
internal fun ViewerHost.notifySystemAudioPolicyChanged() {
    soundController.onSystemAudioPolicyChanged()
    uiSounds.onSystemAudioPolicyChanged()
    notificationTonePreview.onSystemAudioPolicyChanged()
    inventorySoundPreview.onSystemAudioPolicyChanged()
    spokenReadout.onSystemAudioPolicyChanged()
}

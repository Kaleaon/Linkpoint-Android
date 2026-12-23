package app.linkpoint.viewer.audio

import app.linkpoint.viewer.AlertPriority
import app.linkpoint.viewer.ui.SystemDialogMoment

/** Formats a [SystemDialogMoment.ScriptDialogPrompt] surfaced by `SystemDialogQueueBuilder`. */
fun SpokenReadoutFormatter.formatScriptDialogMoment(
    moment: SystemDialogMoment.ScriptDialogPrompt,
    maxChars: Int = SpokenReadoutFormatter.DEFAULT_MAX_UTTERANCE_CHARS,
    strings: SpokenReadoutDialogStrings = SpokenReadoutDialogStrings(),
): String = formatScriptDialog(moment.dialog, maxChars, strings)

/** Convenience helper for enqueueing a [SystemDialogMoment.ScriptDialogPrompt] directly. */
fun SpokenReadoutCoordinator.enqueueScriptDialogMoment(
    moment: SystemDialogMoment.ScriptDialogPrompt,
    priority: AlertPriority = AlertPriority.HIGH,
) {
    enqueueScriptDialog(moment.dialog, priority)
}

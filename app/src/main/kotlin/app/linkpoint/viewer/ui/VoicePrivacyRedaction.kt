package app.linkpoint.viewer.ui

import app.linkpoint.core.net.Messages
import app.linkpoint.core.voice.IncomingVoiceCall
import java.util.UUID

/**
 * Pure display-time redaction for incoming voice call banners (`call.label` and `call.fromName`)
 * under Privacy Shield or RLVa `@shownames=n`.
 *
 * Group call labels remain visible while individual resident caller names are replaced with
 * [anonymousResidentLabel].
 */
internal data class RedactedIncomingVoiceCallDisplay(
    val primaryLabel: String,
    val secondaryFromName: String?,
)

internal fun resolveIncomingVoiceCallDisplay(
    call: IncomingVoiceCall,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): RedactedIncomingVoiceCallDisplay {
    val primaryLabel = if (hideNames && !call.isGroupCall) {
        anonymousResidentLabel
    } else {
        call.label.ifBlank { anonymousResidentLabel }
    }
    val secondaryFromName = if (call.fromName.isNotBlank() && call.fromName != call.label) {
        if (hideNames) anonymousResidentLabel else call.fromName
    } else {
        null
    }
    return RedactedIncomingVoiceCallDisplay(
        primaryLabel = primaryLabel,
        secondaryFromName = secondaryFromName,
    )
}

/**
 * Pure display-time redaction for voice mixer speaker rows, preserving [selfId] while collapsing
 * other residents to [anonymousResidentLabel] when [hideNames] is `true`.
 */
internal fun resolveVoiceSpeakerDisplayName(
    knownName: String?,
    speakerId: UUID,
    selfId: UUID?,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): String {
    val fallback = knownName?.takeIf { it.isNotBlank() } ?: speakerId.toString().take(8)
    return NearbyChatNamePolicy.displayResidentName(
        rawName = fallback,
        residentId = speakerId.takeUnless { it == Messages.NULL_UUID },
        selfId = selfId,
        canShowNames = !hideNames,
        localizedFallback = anonymousResidentLabel,
    )
}

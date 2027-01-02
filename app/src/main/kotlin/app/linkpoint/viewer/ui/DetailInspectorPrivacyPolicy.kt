package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.RlvaPrivacyPolicy
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

/**
 * Pure privacy policy for wide-screen split-pane chrome and trailing detail inspectors.
 *
 * Combines [LocalDisplayPrivacyPolicy] (`Privacy Shield` + global RLVa flags),
 * [RlvaPrivacyRedactor] (including per-avatar `@shownames:<uuid>=add` exceptions),
 * [ViewerHost.canShowNearby], and [app.linkpoint.core.ViewerSession.selfId] without mutating raw
 * session state.
 */
internal data class DetailInspectorPrivacyPolicy(
    val displayPrivacyPolicy: NotificationPrivacyPolicy = NotificationPrivacyPolicy.UNRESTRICTED,
    val rlvaPolicy: RlvaPrivacyPolicy = RlvaPrivacyPolicy.UNRESTRICTED,
    val privacyShieldActive: Boolean = false,
    val canShowNearby: Boolean = true,
    val selfId: UUID? = null,
) {
    val hideLocation: Boolean
        get() = privacyShieldActive || displayPrivacyPolicy.hideLocation || rlvaPolicy.hideLocation

    val hideNamesGlobally: Boolean
        get() = privacyShieldActive || displayPrivacyPolicy.hideNames || rlvaPolicy.hideNames

    val hideNearby: Boolean
        get() = !canShowNearby || rlvaPolicy.hideNearby

    /**
     * Returns `true` when [avatarId]'s resident name may be displayed.
     *
     * - Always allows [selfId] when [allowSelf] is `true`, matching primary screens.
     * - Privacy Shield and explicit non-RLVa [displayPrivacyPolicy] overrides hide all other
     *   resident names with no per-avatar exceptions.
     * - Under RLVa `@shownames=n` (without Privacy Shield), honors per-avatar
     *   `@shownames:<uuid>=add` exceptions via [RlvaPrivacyPolicy.canShowNameFor].
     */
    fun canShowNameFor(
        avatarId: UUID?,
        allowSelf: Boolean = true,
    ): Boolean {
        if (allowSelf && avatarId != null && selfId != null && avatarId == selfId) {
            return true
        }
        if (!hideNamesGlobally) return true
        if (privacyShieldActive) return false
        if (displayPrivacyPolicy.hideNames && !rlvaPolicy.hideNames) return false
        return rlvaPolicy.canShowNameFor(avatarId)
    }

    fun hideNameFor(
        avatarId: UUID?,
        allowSelf: Boolean = true,
    ): Boolean = !canShowNameFor(avatarId = avatarId, allowSelf = allowSelf)

    fun canOpenProfile(
        avatarId: UUID?,
        allowSelf: Boolean = true,
    ): Boolean = avatarId != null && canShowNameFor(avatarId = avatarId, allowSelf = allowSelf)

    fun redactRegionName(
        rawRegionName: String?,
        hiddenFallback: String = PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION,
        emptyFallback: String = RlvaPrivacyRedactor.UNKNOWN_PLACEHOLDER,
    ): String = PrivacyShieldPolicy.redactRegionOrParcelLabel(
        rawLabel = rawRegionName,
        hideLocation = hideLocation,
        hiddenFallback = hiddenFallback,
        emptyFallback = emptyFallback,
    )

    fun redactParcelName(
        rawParcelName: String?,
        hiddenFallback: String = PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION,
        emptyFallback: String = RlvaPrivacyRedactor.UNKNOWN_PLACEHOLDER,
    ): String = PrivacyShieldPolicy.redactRegionOrParcelLabel(
        rawLabel = rawParcelName,
        hideLocation = hideLocation,
        hiddenFallback = hiddenFallback,
        emptyFallback = emptyFallback,
    )

    fun redactParcelDescription(rawDescription: String?): String = if (hideLocation) {
        ""
    } else {
        rawDescription.orEmpty()
    }

    fun redactParcelMusicUrl(
        rawMusicUrl: String?,
        obscureMusic: Boolean,
        hiddenLabel: String,
        noStreamLabel: String,
    ): String {
        val cleanUrl = rawMusicUrl?.trim().orEmpty()
        return when {
            obscureMusic -> hiddenLabel
            hideLocation && cleanUrl.isNotEmpty() -> hiddenLabel
            cleanUrl.isNotEmpty() -> cleanUrl
            else -> noStreamLabel
        }
    }

    fun redactCoordinates(
        x: Float,
        y: Float,
        z: Float,
        hiddenFallback: String = PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION,
        formatInt: (Int) -> String = { it.toString() },
    ): String = if (hideLocation) {
        hiddenFallback
    } else {
        "${formatInt(x.toInt())}, ${formatInt(y.toInt())}, ${formatInt(z.toInt())}"
    }

    fun redactDistanceMeters(
        distanceMeters: Float?,
        hiddenFallback: String = RlvaPrivacyRedactor.UNKNOWN_PLACEHOLDER,
        formatMeters: (Float) -> String,
    ): String {
        if (hideLocation || hideNearby || distanceMeters == null) return hiddenFallback
        return formatMeters(distanceMeters)
    }

    fun redactResidentName(
        rawName: String?,
        avatarId: UUID? = null,
        allowSelf: Boolean = true,
        fallback: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
        emptyFallback: String = RlvaPrivacyRedactor.UNKNOWN_PLACEHOLDER,
    ): String {
        val normalizedId = avatarId?.takeUnless { it == Messages.NULL_UUID }
        if (hideNameFor(normalizedId, allowSelf = allowSelf)) {
            return fallback.trim().ifEmpty { PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME }
        }
        return rawName?.trim()?.takeIf { it.isNotEmpty() } ?: emptyFallback
    }

    fun redactConferenceTitle(
        rawTitle: String?,
        fallback: String = PrivacyShieldPolicy.DEFAULT_REDACTED_CONFERENCE_TITLE,
    ): String = PrivacyShieldPolicy.redactConferenceTitle(
        rawTitle = rawTitle,
        hideNames = hideNamesGlobally,
        fallback = fallback,
    )

    fun redactChatSpeaker(
        entry: ChatEntry,
        fallback: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
    ): String {
        val trimmed = entry.fromName.trim()
        if (trimmed.isEmpty()) return ""
        if (entry.kind == ChatKind.OBJECT_IM) return trimmed
        val senderId = entry.fromId?.takeUnless { it == Messages.NULL_UUID }
        return if (canShowNameFor(senderId, allowSelf = true)) {
            trimmed
        } else {
            fallback.trim().ifEmpty { PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME }
        }
    }

    fun redactTransactionReceiptSummary(
        counterpartyName: String,
        signedAmount: String,
        detailsText: String,
        targetId: UUID?,
        isResident: Boolean,
        residentFallback: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
    ): String {
        val safeCounterparty = if (isResident) {
            redactResidentName(
                rawName = counterpartyName,
                avatarId = targetId,
                fallback = residentFallback,
            )
        } else {
            counterpartyName.trim().ifEmpty { RlvaPrivacyRedactor.UNKNOWN_PLACEHOLDER }
        }
        return "$safeCounterparty | $signedAmount | $detailsText"
    }

    fun canShowMuteUuid(
        type: MuteType,
        id: UUID,
    ): Boolean {
        if (id == MuteListCodec.NULL_UUID) return false
        return when (type) {
            MuteType.AGENT -> canShowNameFor(id)

            MuteType.BY_NAME -> !hideNamesGlobally

            MuteType.OBJECT,
            MuteType.GROUP,
            MuteType.EXTERNAL,
            -> true
        }
    }

    companion object {
        val UNRESTRICTED = DetailInspectorPrivacyPolicy()
    }
}

@Composable
internal fun rememberDetailInspectorPrivacyPolicy(host: ViewerHost): DetailInspectorPrivacyPolicy {
    val displayPrivacyPolicy = LocalDisplayPrivacyPolicy.current
    val privacyShieldState by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val canShowNearby by host.canShowNearby.collectAsStateWithLifecycle()
    val selfId = host.session.selfId
    val rlvaPolicy = remember(rlvaEnabled, rlvaRestrictions, host.session) {
        RlvaPrivacyRedactor.resolve(
            rlvaEnabled = rlvaEnabled,
            rlva = host.session.rlva,
        )
    }
    return remember(
        displayPrivacyPolicy,
        rlvaPolicy,
        privacyShieldState.isActive,
        canShowNearby,
        selfId,
    ) {
        DetailInspectorPrivacyPolicy(
            displayPrivacyPolicy = displayPrivacyPolicy,
            rlvaPolicy = rlvaPolicy,
            privacyShieldActive = privacyShieldState.isActive,
            canShowNearby = canShowNearby,
            selfId = selfId,
        )
    }
}

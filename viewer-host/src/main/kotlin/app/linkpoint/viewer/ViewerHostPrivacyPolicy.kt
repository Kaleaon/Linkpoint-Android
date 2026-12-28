package app.linkpoint.viewer

import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Creates a reactive [StateFlow] of the effective display and notification privacy policy combining
 * Privacy Shield state, [ViewerHost.rlvaEnabled], and live RLVa `@shownames` / `@showloc`
 * restrictions without mutating stored session state.
 */
internal fun ViewerHost.createDisplayPrivacyPolicyFlow(): StateFlow<NotificationPrivacyPolicy> = combine(
    privacyShieldState,
    rlvaEnabled,
    session.rlvaRestrictions,
) { shield, rlvaOn, _ ->
    PrivacyShieldPolicy.resolveNotificationPrivacy(
        privacyShieldActive = shield.isActive,
        canShowNames = !rlvaOn || session.rlva.canShowNames(),
        canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
    )
}.stateIn(
    scope = scope,
    started = SharingStarted.Eagerly,
    initialValue = currentNotificationPrivacyPolicy(),
)

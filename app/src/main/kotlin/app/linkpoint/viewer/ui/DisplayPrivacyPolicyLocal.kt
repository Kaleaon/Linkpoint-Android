package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.ViewerHost

/**
 * Authoritative reactive display privacy policy combining Privacy Shield and RLVa `@shownames` /
 * `@showloc` restrictions. Provided at the root Compose shell from
 * [ViewerHost.displayPrivacyPolicy].
 */
val LocalDisplayPrivacyPolicy = compositionLocalOf { NotificationPrivacyPolicy.UNRESTRICTED }

/**
 * Reads the effective [NotificationPrivacyPolicy] for the current composition. Combines
 * [LocalDisplayPrivacyPolicy] with [ViewerHost.displayPrivacyPolicy] when a [host] is supplied so
 * screens work identically under the root shell and when composed standalone in tests.
 */
@Composable
internal fun currentDisplayPrivacyPolicy(
    host: ViewerHost? = null,
): NotificationPrivacyPolicy {
    val local = LocalDisplayPrivacyPolicy.current
    if (host == null) return local
    val hostPolicy by host.displayPrivacyPolicy.collectAsStateWithLifecycle()
    return NotificationPrivacyPolicy(
        hideNames = local.hideNames || hostPolicy.hideNames,
        hideLocation = local.hideLocation || hostPolicy.hideLocation,
    )
}

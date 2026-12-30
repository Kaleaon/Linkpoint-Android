package app.linkpoint.viewer.ui

import androidx.compose.runtime.compositionLocalOf
import app.linkpoint.viewer.NotificationPrivacyPolicy

/**
 * Authoritative reactive display privacy policy provided by `LinkpointRoot` from
 * `ViewerHost.displayPrivacyPolicy`.
 *
 * Combines Privacy Shield (`PrivacyShieldState.isActive`) and RLVa (`@shownames`, `@showloc`)
 * so overlays, social panels, profiles, land sheets, and Notification Center cards stay in sync
 * without threading ad hoc booleans.
 */
val LocalDisplayPrivacyPolicy = compositionLocalOf { NotificationPrivacyPolicy.UNRESTRICTED }

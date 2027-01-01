package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Compact top-bar indicator and one-tap exit pill surfaced across all navigation tabs and
 * `NavChrome` layouts whenever [PrivacyShieldState.isActive] is `true`.
 */
@Composable
fun PrivacyShieldHeaderPill(
    privacyShield: PrivacyShieldState,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!privacyShield.isActive) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pillShape = look.badgeShape
    val pillContentDescription = stringResource(FeatureWorldToolsR.string.privacy_shield_topbar_pill_cd)
    val pillStateDescription = if (privacyShield.screenRecordingActive) {
        stringResource(ViewerResourceBridge.stringResByName("privacy_shield_topbar_state_recording", "Active while screen recording"))
    } else {
        stringResource(ViewerResourceBridge.stringResByName("privacy_shield_topbar_state_active", "Active"))
    }
    val clickActionLabel = if (privacyShield.screenRecordingActive) {
        stringResource(FeatureWorldToolsR.string.privacy_shield_topbar_recording_action)
    } else {
        stringResource(FeatureWorldToolsR.string.privacy_shield_topbar_turn_off_action)
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .minimumInteractiveComponentSize()
            .clip(pillShape)
            .themedAudioClickable(
                shape = pillShape,
                drawBorder = false,
                role = Role.Button,
                onClickLabel = clickActionLabel,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = pillContentDescription
                stateDescription = pillStateDescription
            }
            .testTag("topbar_privacy_shield_pill"),
        contentAlignment = Alignment.Center,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = pillShape,
            containerColor = cs.tertiaryContainer,
            contentColor = cs.onTertiaryContainer,
            border = LocalLinkpointLook.current.borderStroke(color = cs.tertiary),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = if (compact) LocalLinkpointDensity.current.textButtonHorizontalPadding else LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.PermissionsShield,
                    contentDescription = null,
                    tint = cs.onTertiaryContainer,
                    modifier = Modifier.size(16.dp),
                )
                if (!compact) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.privacy_shield_topbar_pill_label),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onTertiaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Non-blocking privacy notice banner surfaced on Android 14+ when a screenshot is detected while
 * Privacy Shield is inactive.
 */
@Composable
fun PrivacyShieldScreenshotBanner(
    onEnablePrivacyShield: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    applyTopInsetPadding: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val title = stringResource(ViewerResourceBridge.stringResByName("privacy_shield_screenshot_banner_title", "Screenshot detected"))
    val body = stringResource(ViewerResourceBridge.stringResByName("privacy_shield_screenshot_banner_body", "Privacy Shield is off. Enable it to mask balances, region names, and chat previews."))

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        border = look.borderStroke(color = cs.primary),
        modifier = modifier
            .then(
                if (applyTopInsetPadding) {
                    Modifier
                        .safeTopBarPadding()
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                } else {
                    Modifier
                },
            )
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .linkpointPoliteStatus("$title. $body")
            .testTag("privacy_shield_screenshot_banner"),
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = LocalLinkpointDensity.current.menuItemHorizontalPadding, top = LocalLinkpointDensity.current.rowVerticalPadding, end = LocalLinkpointDensity.current.compactSpacing, bottom = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.PermissionsShield,
                contentDescription = null,
                tint = surfaceCs.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = surfaceCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = surfaceCs.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onEnablePrivacyShield,
                variant = ThemedButtonVariant.TONAL,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("privacy_shield_screenshot_banner_enable"),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("privacy_shield_screenshot_banner_enable", "Enable")),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            ThemedIconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("privacy_shield_screenshot_banner_dismiss"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("login_disconnect_dismiss_cd", "Dismiss alert")),
                    tint = surfaceCs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

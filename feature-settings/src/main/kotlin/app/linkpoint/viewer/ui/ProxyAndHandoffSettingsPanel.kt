package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

/**
 * Top-level Proxy & Device Handoff settings panel exposing SOCKS5/HTTP proxy routing
 * configuration and Android 17 device handoff / local-network session release switches.
 */
@Composable
fun ProxyAndHandoffSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current

    val proxyConfig by host.proxyConfig.collectAsStateWithLifecycle()
    val androidHandoffEnabled by host.androidHandoffEnabled.collectAsStateWithLifecycle()
    val localHandoffReleaseEnabled by host.localHandoffReleaseEnabled.collectAsStateWithLifecycle()
    var showProxySettingsSheet by rememberSaveable { mutableStateOf(false) }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONNECTIVITY, presetGroup, cs, lp)
    val proxySummary = proxyRoutingStatusSummary(proxyConfig)
    val proxySubtitlePart = if (proxyConfig.isAnyProxyEnabled) {
        proxySummary
    } else {
        viewerStringResource("settings_proxy_status_badge_direct", "Direct")
    }
    val handoffSubtitlePart = stringResource(
        if (androidHandoffEnabled) {
            FeatureSettingsR.string.settings_proxy_handoff_subtitle_handoff_on
        } else {
            FeatureSettingsR.string.settings_proxy_handoff_subtitle_handoff_off
        },
    )
    val panelSubtitle = viewerStringResource(
        "settings_connection_panel_subtitle",
        "%1\$s · %2\$s",
        proxySubtitlePart,
        handoffSubtitlePart,
    )

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_proxy_handoff_panel_title),
        subtitle = panelSubtitle,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_PROXY_HANDOFF_PANEL_KEY),
    ) {
        val proxyInteractionSource = remember { MutableInteractionSource() }
        val rowShape = LocalLinkpointLook.current.tileShape
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(rowShape)
                .themedInteractiveState(
                    interactionSource = proxyInteractionSource,
                    shape = rowShape,
                )
                .audioClickable(
                    interactionSource = proxyInteractionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                ) {
                    showProxySettingsSheet = true
                }
                .padding(vertical = LocalLinkpointDensity.current.compactSpacing)
                .testTag("settings_proxy_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_proxy_row_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = proxySummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            val (proxyBadgeBg, proxyBadgeFg) = if (proxyConfig.isAnyProxyEnabled) {
                cs.primaryContainer to cs.onPrimaryContainer
            } else {
                cs.surfaceVariant to cs.onSurfaceVariant
            }
            ThemedSurface(
                containerColor = proxyBadgeBg,
                shape = LocalLinkpointLook.current.tileShape,
                modifier = Modifier.testTag("settings_proxy_status_badge"),
            ) {
                Text(
                    text = stringResource(
                        if (proxyConfig.isAnyProxyEnabled) {
                            FeatureSettingsR.string.settings_proxy_status_badge_active
                        } else {
                            ViewerResourceBridge.stringResByName("settings_proxy_status_badge_direct", "Direct")
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = proxyBadgeFg,
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.microSpacing,
                    ),
                )
            }
        }
        if (showProxySettingsSheet) {
            ProxySettingsSheet(
                host = host,
                onDismiss = { showProxySettingsSheet = false },
            )
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_android_handoff_section"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_connection_handoff_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_connection_handoff_enabled_title),
                summary = if (androidHandoffEnabled) {
                    stringResource(FeatureSettingsR.string.settings_connection_handoff_enabled_summary_on)
                } else {
                    stringResource(FeatureSettingsR.string.settings_connection_handoff_enabled_summary_off)
                },
                checked = androidHandoffEnabled,
                onCheckedChange = { host.setAndroidHandoffEnabled(it) },
                modifier = Modifier.testTag("settings_android_handoff_toggle"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_connection_handoff_local_release_title),
                summary = if (localHandoffReleaseEnabled) {
                    stringResource(FeatureSettingsR.string.settings_connection_handoff_local_release_summary_on)
                } else {
                    stringResource(FeatureSettingsR.string.settings_connection_handoff_local_release_summary_off)
                },
                checked = localHandoffReleaseEnabled,
                onCheckedChange = { host.setLocalHandoffReleaseEnabled(it) },
                enabled = androidHandoffEnabled,
                modifier = Modifier.testTag("settings_local_handoff_release_toggle"),
            )
        }
    }
}

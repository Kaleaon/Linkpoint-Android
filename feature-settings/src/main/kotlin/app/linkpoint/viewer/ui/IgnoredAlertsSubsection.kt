package app.linkpoint.viewer.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.IgnoredAlertRecord
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.feature.settings.R as FeatureSettingsR

/**
 * Inline Ignored Alerts subsection inside Notification Alerts settings showing
 * simulator and object alerts muted via "Don't show this again", per-alert
 * Restore actions, and a full-width Restore All button.
 */
@Composable
fun IgnoredAlertsSubsection(
    ignoredAlerts: List<IgnoredAlertRecord>,
    onRestoreAlert: (String) -> Unit,
    onRestoreAll: () -> Unit,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_ignored_alerts_section"),
        verticalArrangement = Arrangement.spacedBy(listSpacing),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_ignored_alerts_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
                modifier = Modifier
                    .linkpointHeading()
                    .testTag("settings_ignored_alerts_heading"),
            )
            Text(
                text = pluralStringResource(
                    id = FeatureSettingsR.plurals.settings_ignored_alerts_count,
                    count = ignoredAlerts.size,
                    ignoredAlerts.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_ignored_alerts_count"),
            )
        }

        if (ignoredAlerts.isEmpty()) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_ignored_alerts_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = density.itemSpacing)
                    .testTag("settings_ignored_alerts_empty"),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_ignored_alerts_list"),
            ) {
                ignoredAlerts.forEachIndexed { index, entry ->
                    if (index > 0) {
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    }
                    IgnoredAlertRow(
                        entry = entry,
                        index = index,
                        nowMs = nowMs,
                        onRestore = { onRestoreAlert(entry.alertKey) },
                    )
                }
            }

            ThemedButton(
                onClick = onRestoreAll,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_ignored_alerts_restore_all"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.ResetUndo,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(density.itemSpacing))
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_ignored_alerts_restore_all),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Text(
            text = stringResource(FeatureSettingsR.string.settings_ignored_alerts_safety_note),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_ignored_alerts_safety_note"),
        )
    }
}

@Composable
private fun IgnoredAlertRow(
    entry: IgnoredAlertRecord,
    index: Int,
    nowMs: Long,
    onRestore: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val sourceLabel = stringResource(
        if (entry.senderIsObject) {
            FeatureSettingsR.string.settings_ignored_alerts_source_object
        } else {
            FeatureSettingsR.string.settings_ignored_alerts_source_simulator
        },
    )
    val mutedTimeLabel = formatIgnoredAlertTimestamp(
        ignoredAtMs = entry.ignoredAtMs,
        nowMs = nowMs,
    )
    val metadataText = if (mutedTimeLabel != null) {
        "$sourceLabel · $mutedTimeLabel"
    } else {
        sourceLabel
    }
    val restoreCd = stringResource(FeatureSettingsR.string.settings_ignored_alerts_restore_cd, entry.label)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .padding(vertical = density.itemSpacing)
            .testTag("settings_ignored_alert_row_$index"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Text(
                text = entry.label,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = metadataText,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onRestore,
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = restoreCd }
                .testTag("settings_ignored_alert_restore_$index"),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_ignored_alerts_restore),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun formatIgnoredAlertTimestamp(
    ignoredAtMs: Long,
    nowMs: Long,
): String? {
    if (ignoredAtMs <= 0L) return null
    val elapsedMs = (nowMs - ignoredAtMs).coerceAtLeast(0L)
    return when {
        elapsedMs < DateUtils.DAY_IN_MILLIS -> {
            stringResource(FeatureSettingsR.string.settings_ignored_alerts_muted_today)
        }

        elapsedMs < DateUtils.DAY_IN_MILLIS * 2L -> {
            stringResource(FeatureSettingsR.string.settings_ignored_alerts_muted_yesterday)
        }

        else -> {
            val relative = DateUtils.getRelativeTimeSpanString(
                ignoredAtMs,
                nowMs,
                DateUtils.DAY_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE,
            ).toString()
            stringResource(FeatureSettingsR.string.settings_ignored_alerts_muted_relative, relative)
        }
    }
}

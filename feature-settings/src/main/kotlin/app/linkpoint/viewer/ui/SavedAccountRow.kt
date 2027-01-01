package app.linkpoint.viewer.ui

import android.media.RingtoneManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccountAccentSwatchRow
import app.linkpoint.viewer.ui.components.AccountRoleBadgePill
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberResolvedAccountAccentColor
import app.linkpoint.viewer.ui.components.resolveAccountAccentContainerColor
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun SavedAccountRow(
    profile: SavedAccountProfile,
    gridLabel: String,
    isActive: Boolean,
    isMonitored: Boolean,
    monitorDisabled: Boolean,
    hasSavedPassword: Boolean,
    cardShape: androidx.compose.ui.graphics.Shape,
    onMonitor: () -> Unit,
    onSwitch: () -> Unit,
    onRemove: () -> Unit,
    identityEditorExpanded: Boolean = false,
    onToggleIdentityEditor: (() -> Unit)? = null,
    onUpdateIdentity: (
        (
            accentColorKey: String?,
            roleBadge: String?,
            notificationToneUri: String?,
            useDistinctNotificationGroup: Boolean,
        ) -> Unit
    )? = null,
    onPickNotificationTone: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val context = LocalContext.current
    val surfaceColor = cs.surfaceContainerLow
    val resolvedAccent = profile.resolvedAccentColor()
    val accentColor = rememberResolvedAccountAccentColor(
        accent = resolvedAccent,
        surfaceColor = surfaceColor,
    )
    val sanitizedBadge = profile.sanitizedRoleBadge()

    ThemedSurface(
        shape = cardShape,
        containerColor = when {
            isActive -> resolveAccountAccentContainerColor(accentColor, surfaceColor, alpha = 0.14f)
            isMonitored -> resolveAccountAccentContainerColor(accentColor, surfaceColor, alpha = 0.08f)
            else -> null
        },
        borderColor = when {
            isActive || isMonitored || identityEditorExpanded -> accentColor
            else -> null
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(accentColor)
                    .testTag("alt_accent_bar_${profile.gridKey}_${profile.residentName}"),
            )
            Column(
                modifier =
                Modifier
                    .weight(1f)
                    .padding(
                        horizontal = LocalLinkpointDensity.current.listSpacing,
                        vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = profile.residentName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (sanitizedBadge != null) {
                                AccountRoleBadgePill(
                                    label = sanitizedBadge,
                                    accentColor = accentColor,
                                    surfaceColor = surfaceColor,
                                    modifier = Modifier.testTag("alt_role_badge_${profile.gridKey}_${profile.residentName}"),
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = if (isActive) {
                                    stringResource(FeatureSettingsR.string.social_accounts_grid_active, gridLabel)
                                } else {
                                    gridLabel
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isActive) accentColor else contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (hasSavedPassword) {
                                Icon(
                                    imageVector = LinkpointIcons.System.AuthKey,
                                    contentDescription = stringResource(FeatureSettingsR.string.social_accounts_saved_password_cd),
                                    tint = accentColor,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                    if (onToggleIdentityEditor != null && onUpdateIdentity != null) {
                        ThemedIconButton(
                            onClick = onToggleIdentityEditor,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("alt_customize_${profile.gridKey}_${profile.residentName}"),
                        ) {
                            Icon(
                                imageVector = if (identityEditorExpanded) {
                                    LinkpointIcons.Nav.ChevronUp
                                } else {
                                    LinkpointIcons.Action.Edit
                                },
                                contentDescription = stringResource(
                                    FeatureSettingsR.string.account_identity_customize_cd,
                                    profile.residentName,
                                ),
                                tint = if (identityEditorExpanded) accentColor else contentCs.onSurfaceVariant,
                            )
                        }
                    }
                    ThemedIconButton(
                        onClick = onRemove,
                        modifier =
                        Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("alt_remove_${profile.gridKey}_${profile.residentName}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Trash,
                            contentDescription = stringResource(FeatureSettingsR.string.social_accounts_remove_resident_cd, profile.residentName),
                            tint = contentCs.onSurfaceVariant,
                        )
                    }
                }
                if (identityEditorExpanded && onUpdateIdentity != null) {
                    var roleDraft by remember(profile.gridKey, profile.residentName, profile.roleBadge) {
                        mutableStateOf(profile.roleBadge.orEmpty())
                    }
                    val toneDefaultLabel = stringResource(FeatureSettingsR.string.account_identity_tone_default)
                    val toneSilentLabel = stringResource(FeatureSettingsR.string.account_identity_tone_silent)
                    val toneLabel = remember(profile.notificationToneUri, toneDefaultLabel, toneSilentLabel) {
                        when {
                            profile.notificationToneUri.isNullOrBlank() -> toneDefaultLabel

                            Prefs.isSilentNotificationTone(profile.notificationToneUri) -> toneSilentLabel

                            else -> runCatching {
                                RingtoneManager.getRingtone(context, profile.notificationToneUri?.toUri())
                                    ?.getTitle(context)
                                    ?.takeIf { it.isNotBlank() }
                            }.getOrNull() ?: toneDefaultLabel
                        }
                    }
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alt_identity_editor_${profile.gridKey}_${profile.residentName}"),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = stringResource(FeatureSettingsR.string.account_identity_accent_color_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        AccountAccentSwatchRow(
                            selected = resolvedAccent,
                            surfaceColor = surfaceColor,
                            isLight = lp.isLight,
                            onSelect = { preset ->
                                onUpdateIdentity(
                                    preset.key,
                                    roleDraft.trim().takeIf { it.isNotEmpty() },
                                    profile.notificationToneUri,
                                    profile.useDistinctNotificationGroup,
                                )
                            },
                            swatchTestTagPrefix = "alt_accent_${profile.gridKey}_${profile.residentName}_",
                        )
                        ThemedTextField(
                            value = roleDraft,
                            onValueChange = { raw ->
                                val trimmedLength = raw.take(SavedAccountProfile.MAX_ROLE_BADGE_LENGTH)
                                roleDraft = trimmedLength
                                onUpdateIdentity(
                                    profile.accentColorKey ?: resolvedAccent.key,
                                    SavedAccountProfile.normalizeRoleBadge(trimmedLength),
                                    profile.notificationToneUri,
                                    profile.useDistinctNotificationGroup,
                                )
                            },
                            label = { Text(stringResource(FeatureSettingsR.string.account_identity_role_tag_label)) },
                            placeholder = { Text(stringResource(FeatureSettingsR.string.account_identity_role_tag_placeholder)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("alt_role_badge_input_${profile.gridKey}_${profile.residentName}"),
                        )
                        ThemedSwitchRow(
                            title = stringResource(FeatureSettingsR.string.account_identity_distinct_group_title),
                            summary = stringResource(FeatureSettingsR.string.account_identity_distinct_group_summary),
                            checked = profile.useDistinctNotificationGroup,
                            onCheckedChange = { checked ->
                                onUpdateIdentity(
                                    profile.accentColorKey ?: resolvedAccent.key,
                                    SavedAccountProfile.normalizeRoleBadge(roleDraft),
                                    profile.notificationToneUri,
                                    checked,
                                )
                            },
                            modifier = Modifier.testTag("alt_distinct_group_switch_${profile.gridKey}_${profile.residentName}"),
                        )
                        if (onPickNotificationTone != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(FeatureSettingsR.string.account_identity_tone_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = contentCs.onSurface,
                                    )
                                    Text(
                                        text = toneLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                ThemedButton(
                                    onClick = onPickNotificationTone,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("alt_tone_picker_${profile.gridKey}_${profile.residentName}"),
                                ) {
                                    Text(stringResource(FeatureSettingsR.string.account_identity_tone_choose))
                                }
                            }
                        }
                    }
                }
                if (!isActive) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        ThemedEntityActionButton(
                            actionLabel = stringResource(
                                if (isMonitored) {
                                    FeatureSettingsR.string.social_presence_and_logs_monitoring
                                } else {
                                    FeatureSettingsR.string.social_presence_and_logs_monitor
                                },
                            ),
                            entityName = profile.residentName,
                            style = if (isMonitored) EntityActionButtonStyle.TONAL else EntityActionButtonStyle.OUTLINED,
                            icon = LinkpointIcons.Action.VisibilityOn,
                            enabled = !monitorDisabled,
                            onClick = onMonitor,
                            modifier = Modifier.testTag("alt_monitor_${profile.gridKey}_${profile.residentName}"),
                        )
                        ThemedEntityActionButton(
                            actionLabel = stringResource(FeatureSettingsR.string.social_presence_and_logs_switch),
                            entityName = profile.residentName,
                            style = EntityActionButtonStyle.TONAL,
                            icon = LinkpointIcons.Avatar.SwitchAccount,
                            onClick = onSwitch,
                            modifier = Modifier.testTag("alt_switch_${profile.gridKey}_${profile.residentName}"),
                        )
                    }
                }
            }
        }
    }
}

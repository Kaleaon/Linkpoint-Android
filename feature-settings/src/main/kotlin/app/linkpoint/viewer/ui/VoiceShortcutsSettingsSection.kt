package app.linkpoint.viewer.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.viewer.LauncherShortcutPlanner
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.VoiceShortcutsSyncSummary
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource

const val SETTINGS_VOICE_SHORTCUTS_PANEL_KEY = "settings_voice_shortcuts_panel"

data class VoiceShortcutSyncedItemPreview(
    val id: String,
    val title: String,
    val isRoutine: Boolean,
)

@Composable
fun VoiceShortcutsSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val context = LocalContext.current
    val syncEnabled by host.voiceShortcutsSyncEnabled.collectAsStateWithLifecycle()
    val confirmRoutines by host.voiceShortcutsConfirmRoutines.collectAsStateWithLifecycle()
    val summary by host.voiceShortcutsSyncSummary.collectAsStateWithLifecycle()
    val routines by host.allRoutines.collectAsStateWithLifecycle()
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()

    val syncedRoutineItems = remember(routines, summary.syncedRoutineIds, context) {
        val eligibleById = routines
            .filter { routine ->
                routine.steps.isNotEmpty() &&
                    routine.steps.all { step -> QuickRoutineRunner.isToolAllowedInRoutine(step.toolName) }
            }
            .associateBy { it.id }
        val orderedIds = if (summary.syncedRoutineIds.isNotEmpty()) {
            summary.syncedRoutineIds
        } else {
            eligibleById.keys.take(LauncherShortcutPlanner.MAX_ASSISTANT_ROUTINES)
        }
        orderedIds.mapNotNull { id ->
            eligibleById[id]?.let { routine ->
                VoiceShortcutSyncedItemPreview(
                    id = "routine:$id",
                    title = LocalizedQuickRoutines.localizedName(context, routine),
                    isRoutine = true,
                )
            }
        }
    }

    val syncedLandmarkItems = remember(favoriteLandmarks, summary.syncedLandmarkNames) {
        val names = if (summary.syncedLandmarkNames.isNotEmpty()) {
            summary.syncedLandmarkNames
        } else {
            favoriteLandmarks
                .map { it.name.trim() }
                .filter { it.isNotEmpty() }
                .take(1 + LauncherShortcutPlanner.MAX_ASSISTANT_LANDMARKS)
        }
        names.mapIndexed { index, name ->
            VoiceShortcutSyncedItemPreview(
                id = "landmark:$index:$name",
                title = name,
                isRoutine = false,
            )
        }
    }

    VoiceShortcutsSettingsContent(
        presetGroup = presetGroup,
        syncEnabled = syncEnabled,
        confirmRoutines = confirmRoutines,
        summary = summary,
        syncedRoutines = syncedRoutineItems,
        syncedLandmarks = syncedLandmarkItems,
        onSyncEnabledChange = host::setVoiceShortcutsSyncEnabled,
        onConfirmRoutinesChange = host::setVoiceShortcutsConfirmRoutines,
        onSyncNow = { val _ = host.syncVoiceShortcutsNow() },
        modifier = modifier,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
    )
}

@Composable
fun VoiceShortcutsSettingsContent(
    presetGroup: PaletteFamily,
    syncEnabled: Boolean,
    confirmRoutines: Boolean,
    summary: VoiceShortcutsSyncSummary,
    syncedRoutines: List<VoiceShortcutSyncedItemPreview>,
    syncedLandmarks: List<VoiceShortcutSyncedItemPreview>,
    onSyncEnabledChange: (Boolean) -> Unit,
    onConfirmRoutinesChange: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    nowMs: Long = System.currentTimeMillis(),
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONTROLS, presetGroup, cs, lp)

    val subtitle = when {
        !syncEnabled -> viewerStringResource("settings_voice_shortcuts_subtitle_paused", "Google Assistant · Dynamic sync paused")

        summary.lastSyncedAtMs != null -> viewerStringResource(
            "settings_voice_shortcuts_subtitle_synced",
            "Google Assistant · %1\$d dynamic synced",
            summary.dynamicCount,
        )

        else -> viewerStringResource("settings_voice_shortcuts_subtitle_ready", "Google Assistant · Ready to sync")
    }

    val lastSyncedAtMs = summary.lastSyncedAtMs
    val statusCaption = when {
        !syncEnabled -> viewerStringResource(
            "settings_voice_shortcuts_status_paused",
            "Dynamic shortcut sync is paused · %1\$d static commands active",
            summary.staticCount,
        )

        lastSyncedAtMs != null -> {
            val elapsedMs = (nowMs - lastSyncedAtMs).coerceAtLeast(0L)
            val relativeTime = if (elapsedMs < DateUtils.MINUTE_IN_MILLIS) {
                viewerStringResource("settings_voice_shortcuts_just_now", "just now")
            } else {
                DateUtils.getRelativeTimeSpanString(
                    lastSyncedAtMs,
                    nowMs,
                    DateUtils.MINUTE_IN_MILLIS,
                    DateUtils.FORMAT_ABBREV_RELATIVE,
                ).toString()
            }
            viewerStringResource(
                "settings_voice_shortcuts_status_synced",
                "Last synced %1\$s · %2\$d static, %3\$d dynamic",
                relativeTime,
                summary.staticCount,
                summary.dynamicCount,
            )
        }

        else -> viewerStringResource(
            "settings_voice_shortcuts_status_never",
            "Not synced yet · %1\$d static commands ready",
            summary.staticCount,
        )
    }

    ThemedToolPanel(
        title = viewerStringResource("settings_voice_shortcuts_panel_title", "Voice Shortcuts"),
        subtitle = subtitle,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_VOICE_SHORTCUTS_PANEL_KEY),
    ) {
        Column(
            verticalArrangement = densityTokens.sectionArrangement,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    verticalArrangement = densityTokens.listArrangement,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        horizontalArrangement = densityTokens.listArrangement,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        VoiceShortcutIconBadge(
                            icon = LinkpointIcons.Media.VoiceMic,
                            containerColor = contentCs.primaryContainer,
                            contentColor = contentCs.onPrimaryContainer,
                            size = 44.dp,
                            iconSize = 22.dp,
                        )
                        Column(
                            verticalArrangement = densityTokens.microArrangement,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = viewerStringResource("settings_voice_shortcuts_panel_title", "Voice Shortcuts"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = contentCs.onSurface,
                            )
                            Text(
                                text = viewerStringResource("settings_voice_shortcuts_description", "Invoke Linkpoint hands-free with Google Assistant and Gemini on Android 10–15."),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                            )
                        }
                    }

                    ThemedHorizontalDivider()

                    ThemedSwitchRow(
                        title = viewerStringResource("settings_voice_shortcuts_sync_dynamic_title", "Sync dynamic shortcuts"),
                        summary = viewerStringResource("settings_voice_shortcuts_sync_dynamic_summary", "Share favorite landmarks and Quick Routines with Assistant"),
                        checked = syncEnabled,
                        onCheckedChange = onSyncEnabledChange,
                        modifier = Modifier.testTag("settings_voice_shortcuts_sync_dynamic_switch"),
                    )

                    ThemedSwitchRow(
                        title = viewerStringResource("settings_voice_shortcuts_confirm_routines_title", "Confirm before running routines"),
                        summary = viewerStringResource("settings_voice_shortcuts_confirm_routines_summary", "Show a confirmation dialog for voice-triggered routines"),
                        checked = confirmRoutines,
                        onCheckedChange = onConfirmRoutinesChange,
                        modifier = Modifier.testTag("settings_voice_shortcuts_confirm_routines_switch"),
                    )

                    ThemedButton(
                        onClick = onSyncNow,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_voice_shortcuts_sync_now_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(densityTokens.compactSpacing))
                        Text(text = viewerStringResource("settings_voice_shortcuts_sync_now_button", "Sync Shortcuts Now"))
                    }

                    Text(
                        text = statusCaption,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .linkpointPoliteStatus()
                            .testTag("settings_voice_shortcuts_status_text"),
                    )
                }
            }

            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                val frostedCs = MaterialTheme.colorScheme
                Column(
                    verticalArrangement = densityTokens.listArrangement,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = viewerStringResource("settings_voice_shortcuts_section_core", "Core Voice Commands"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = frostedCs.primary,
                    )
                    VoiceCommandPhraseRow(
                        icon = LinkpointIcons.Nav.Home,
                        iconContainerColor = frostedCs.surfaceContainerHighest,
                        iconTint = frostedCs.onSurfaceVariant,
                        title = viewerStringResource("shortcut_teleport_home_short", "Teleport Home"),
                        phrase = viewerStringResource("settings_voice_shortcuts_phrase_teleport_home", "Hey Google, teleport home in Linkpoint"),
                    )
                    VoiceCommandPhraseRow(
                        icon = LinkpointIcons.Media.VoiceMicOff,
                        iconContainerColor = frostedCs.surfaceContainerHighest,
                        iconTint = frostedCs.onSurfaceVariant,
                        title = viewerStringResource("shortcut_mute_voice_short", "Mute Voice"),
                        phrase = viewerStringResource("settings_voice_shortcuts_phrase_mute_voice", "Hey Google, mute voice in Linkpoint"),
                    )
                    VoiceCommandPhraseRow(
                        icon = LinkpointIcons.Nav.FriendsGroups,
                        iconContainerColor = frostedCs.surfaceContainerHighest,
                        iconTint = frostedCs.onSurfaceVariant,
                        title = viewerStringResource("shortcut_online_friends_short", "Online Friends"),
                        phrase = viewerStringResource("settings_voice_shortcuts_phrase_online_friends", "Hey Google, open online friends in Linkpoint"),
                    )
                    VoiceCommandPhraseRow(
                        icon = LinkpointIcons.Action.Upload,
                        iconContainerColor = frostedCs.surfaceContainerHighest,
                        iconTint = frostedCs.onSurfaceVariant,
                        title = viewerStringResource("shortcut_upload_texture_short", "Upload Texture"),
                        phrase = viewerStringResource("settings_voice_shortcuts_phrase_upload_texture", "Hey Google, upload texture in Linkpoint"),
                    )
                }
            }

            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                val innerCs = MaterialTheme.colorScheme
                Column(
                    verticalArrangement = densityTokens.listArrangement,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = viewerStringResource("settings_voice_shortcuts_section_synced", "Synced Routines & Landmarks"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = innerCs.primary,
                    )
                    when {
                        !syncEnabled -> {
                            Text(
                                text = viewerStringResource("settings_voice_shortcuts_paused_synced", "Turn on Sync dynamic shortcuts to expose favorite landmarks and Quick Routines to Google Assistant."),
                                style = MaterialTheme.typography.bodySmall,
                                color = innerCs.onSurfaceVariant,
                                modifier = Modifier.testTag("settings_voice_shortcuts_paused_message"),
                            )
                        }

                        syncedRoutines.isEmpty() && syncedLandmarks.isEmpty() -> {
                            Text(
                                text = viewerStringResource("settings_voice_shortcuts_empty_synced", "No favorite landmarks or eligible Quick Routines are synced yet. Star a landmark or add a Quick Routine, then tap Sync Shortcuts Now."),
                                style = MaterialTheme.typography.bodySmall,
                                color = innerCs.onSurfaceVariant,
                                modifier = Modifier.testTag("settings_voice_shortcuts_empty_message"),
                            )
                        }

                        else -> {
                            syncedRoutines.forEach { item ->
                                VoiceCommandPhraseRow(
                                    icon = LinkpointIcons.World.TeleportZap,
                                    iconContainerColor = innerCs.secondaryContainer,
                                    iconTint = innerCs.onSecondaryContainer,
                                    title = item.title,
                                    phrase = viewerStringResource(
                                        "settings_voice_shortcuts_phrase_routine",
                                        "Hey Google, run %1\$s in Linkpoint",
                                        item.title,
                                    ),
                                    badgeLabel = if (confirmRoutines) {
                                        viewerStringResource("settings_voice_shortcuts_badge_ask_first", "Ask first")
                                    } else {
                                        null
                                    },
                                    badgeContainerColor = innerCs.primaryContainer,
                                    badgeContentColor = innerCs.onPrimaryContainer,
                                )
                            }
                            syncedLandmarks.forEach { item ->
                                VoiceCommandPhraseRow(
                                    icon = LinkpointIcons.World.LandmarkPin,
                                    iconContainerColor = innerCs.tertiaryContainer,
                                    iconTint = innerCs.onTertiaryContainer,
                                    title = item.title,
                                    phrase = viewerStringResource(
                                        "settings_voice_shortcuts_phrase_landmark",
                                        "Hey Google, go to %1\$s in Linkpoint",
                                        item.title,
                                    ),
                                    badgeLabel = viewerStringResource("settings_voice_shortcuts_badge_landmark", "Landmark"),
                                    badgeContainerColor = innerCs.surfaceContainerHighest,
                                    badgeContentColor = innerCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceShortcutIconBadge(
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
) {
    val look = LocalLinkpointLook.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(look.badgeShape)
            .background(containerColor),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun VoiceCommandPhraseRow(
    icon: ImageVector,
    iconContainerColor: Color,
    iconTint: Color,
    title: String,
    phrase: String,
    badgeLabel: String? = null,
    badgeContainerColor: Color = Color.Transparent,
    badgeContentColor: Color = Color.Unspecified,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    Row(
        horizontalArrangement = densityTokens.listArrangement,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        VoiceShortcutIconBadge(
            icon = icon,
            containerColor = iconContainerColor,
            contentColor = iconTint,
        )
        Column(
            verticalArrangement = densityTokens.microArrangement,
            modifier = Modifier.weight(1f),
        ) {
            Row(
                horizontalArrangement = densityTokens.itemArrangement,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!badgeLabel.isNullOrBlank()) {
                    ThemedSurface(
                        shape = look.badgeShape,
                        containerColor = badgeContainerColor,
                        contentColor = badgeContentColor,
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = badgeContentColor,
                            modifier = Modifier.padding(
                                horizontal = densityTokens.hudChipHorizontalPadding,
                                vertical = densityTokens.microSpacing,
                            ),
                        )
                    }
                }
            }
            Text(
                text = phrase,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

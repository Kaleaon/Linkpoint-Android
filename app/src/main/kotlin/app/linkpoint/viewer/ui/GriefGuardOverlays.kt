package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardSpamChannel
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import java.util.UUID

@Composable
internal fun griefGuardReasonLabel(reason: GriefGuardAnomalyKind): String = when (reason) {
    GriefGuardAnomalyKind.PARTICLE_FLOOD -> stringResource(R.string.world_grief_guard_reason_particle_flood)
    GriefGuardAnomalyKind.SOUND_SPAM -> stringResource(R.string.world_grief_guard_reason_sound_spam)
    GriefGuardAnomalyKind.AVATAR_CRASHER_ARC -> stringResource(R.string.world_grief_guard_reason_crasher_arc)
    GriefGuardAnomalyKind.AVATAR_ATTACHMENT_BURST -> stringResource(R.string.world_grief_guard_reason_attachment_burst)
    GriefGuardAnomalyKind.CHAT_FLOOD -> stringResource(R.string.world_grief_guard_reason_chat_flood)
    GriefGuardAnomalyKind.IM_FLOOD -> stringResource(R.string.world_grief_guard_reason_im_flood)
    GriefGuardAnomalyKind.SCRIPT_DIALOG_FLOOD -> stringResource(R.string.world_grief_guard_reason_script_dialog_flood)
    GriefGuardAnomalyKind.OFFER_FLOOD -> stringResource(R.string.world_grief_guard_reason_offer_flood)
    GriefGuardAnomalyKind.TELEPORT_LURE_FLOOD -> stringResource(R.string.world_grief_guard_reason_teleport_lure_flood)
    GriefGuardAnomalyKind.NEWLINE_FLOOD -> stringResource(R.string.world_grief_guard_reason_newline_flood)
}

@Composable
internal fun griefGuardDetailLabel(detail: GriefGuardIncidentDetail): String = when (detail) {
    is GriefGuardIncidentDetail.ParticleFlood -> {
        val formattedSprites = LocaleFormatters.formatInteger(detail.spriteCount)
        val budgetPct = detail.budgetSharePercent?.takeIf { it > 0 }
        if (budgetPct != null) {
            pluralStringResource(
                R.plurals.world_grief_guard_detail_particle_flood_budget,
                detail.spriteCount,
                formattedSprites,
                LocaleFormatters.formatInteger(budgetPct),
            )
        } else {
            pluralStringResource(
                R.plurals.world_grief_guard_detail_particle_flood,
                detail.spriteCount,
                formattedSprites,
            )
        }
    }

    is GriefGuardIncidentDetail.SoundSpam -> {
        val formattedTriggers = LocaleFormatters.formatInteger(detail.triggeredCount)
        val formattedWindow = LocaleFormatters.formatDurationSeconds(
            seconds = detail.windowSeconds.toFloat(),
            decimals = 0,
            template = stringResource(R.string.world_grief_guard_detail_window_seconds),
        )
        pluralStringResource(
            R.plurals.world_grief_guard_detail_sound_spam,
            detail.triggeredCount,
            formattedTriggers,
            formattedWindow,
        )
    }

    is GriefGuardIncidentDetail.AvatarCrasherArc -> {
        pluralStringResource(
            R.plurals.world_grief_guard_detail_crasher_arc,
            detail.attachmentCount,
            LocaleFormatters.formatInteger(detail.arcScore),
            LocaleFormatters.formatInteger(detail.attachmentCount),
        )
    }

    is GriefGuardIncidentDetail.AvatarAttachmentBurst -> {
        val signedDelta = LocaleFormatters.isolateLtr("+${LocaleFormatters.formatInteger(detail.burstDelta)}")
        pluralStringResource(
            R.plurals.world_grief_guard_detail_attachment_burst,
            detail.burstDelta,
            signedDelta,
        )
    }

    is GriefGuardIncidentDetail.EventFlood -> {
        val formattedCount = LocaleFormatters.formatInteger(detail.eventCount)
        val formattedWindow = LocaleFormatters.formatDurationSeconds(
            seconds = detail.windowSeconds.toFloat(),
            decimals = 0,
            template = stringResource(R.string.world_grief_guard_detail_window_seconds),
        )
        val pluralRes = when (detail.channel) {
            GriefGuardSpamChannel.CHAT -> R.plurals.world_grief_guard_detail_chat_flood
            GriefGuardSpamChannel.IM -> R.plurals.world_grief_guard_detail_im_flood
            GriefGuardSpamChannel.SCRIPT_DIALOG -> R.plurals.world_grief_guard_detail_script_dialog_flood
            GriefGuardSpamChannel.OFFER -> R.plurals.world_grief_guard_detail_offer_flood
            GriefGuardSpamChannel.TELEPORT_LURE -> R.plurals.world_grief_guard_detail_teleport_lure_flood
        }
        pluralStringResource(
            pluralRes,
            detail.eventCount,
            formattedCount,
            formattedWindow,
        )
    }

    is GriefGuardIncidentDetail.NewlineFlood -> {
        val formattedLines = LocaleFormatters.formatInteger(detail.newlineCount)
        val pluralRes = when (detail.channel) {
            GriefGuardSpamChannel.CHAT -> R.plurals.world_grief_guard_detail_newline_flood_chat

            GriefGuardSpamChannel.IM -> R.plurals.world_grief_guard_detail_newline_flood_im

            GriefGuardSpamChannel.SCRIPT_DIALOG,
            GriefGuardSpamChannel.OFFER,
            GriefGuardSpamChannel.TELEPORT_LURE,
            -> R.plurals.world_grief_guard_detail_newline_flood
        }
        pluralStringResource(
            pluralRes,
            detail.newlineCount,
            formattedLines,
        )
    }
}

/**
 * Non-blocking HUD banner rendered in [WorldScreen]'s Top-Center banner slot when either
 * Grief Panic Shield is active or [app.linkpoint.core.scene.GriefGuardCoordinator] has
 * auto-quarantined a griefing source.
 */
@Composable
internal fun GriefGuardHudBanner(
    panicShield: GriefPanicShieldState,
    griefGuardState: GriefGuardState,
    onOpenQuarantineTray: () -> Unit,
    onTurnOffPanicShield: () -> Unit,
    onUndoIncident: (UUID) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val latestIncident = griefGuardState.latestBannerIncident
    val showPanicMode = panicShield.active

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = if (showPanicMode) cs.errorContainer else cs.secondaryContainer,
        contentColor = if (showPanicMode) cs.onErrorContainer else cs.onSecondaryContainer,
        contentPadding = PaddingValues(
            horizontal = if (look.look.card == CardStyle.RULE) 2.dp else density.cardPadding,
            vertical = density.listSpacing,
        ),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("world_grief_guard_banner"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = if (showPanicMode) LinkpointIcons.System.Security else LinkpointIcons.System.PermissionsShield,
                    contentDescription = null,
                    tint = if (showPanicMode) cs.onErrorContainer else cs.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                ) {
                    if (showPanicMode) {
                        Text(
                            text = stringResource(R.string.world_grief_guard_panic_banner_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onErrorContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.world_grief_guard_panic_banner_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onErrorContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (latestIncident != null) {
                        val targetLabel = latestIncident.objectName
                            ?: latestIncident.offenderName
                            ?: latestIncident.targetId.toString().take(8)
                        Text(
                            text = stringResource(R.string.world_grief_guard_quarantine_banner_title, targetLabel),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${griefGuardReasonLabel(latestIncident.reason)} • ${griefGuardDetailLabel(latestIncident.detail)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSecondaryContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.End),
            ) {
                if (!showPanicMode && latestIncident != null) {
                    ThemedButton(
                        onClick = { onUndoIncident(latestIncident.targetId) },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_grief_guard_undo_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.world_grief_guard_action_undo),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                ThemedButton(
                    onClick = onOpenQuarantineTray,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_grief_guard_open_tray_button"),
                ) {
                    Text(
                        text = if (griefGuardState.activeIncidentCount > 0) {
                            stringResource(
                                R.string.world_tools_grief_quarantine_tray_count,
                                griefGuardState.activeIncidentCount,
                            )
                        } else {
                            stringResource(R.string.world_grief_guard_action_quarantine)
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (showPanicMode) {
                    ThemedButton(
                        onClick = onTurnOffPanicShield,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_grief_guard_disable_shield_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.world_grief_guard_action_turn_off),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                } else {
                    ThemedIconButton(
                        onClick = onDismissBanner,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("world_grief_guard_dismiss_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(R.string.world_grief_guard_action_dismiss),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Quarantine & Incident Tray sheet providing one-tap Grief Panic Shield control plus per-incident
 * Restore (session-exempt), Blacklist Permanently, and Report Abuse (pre-filled dialog) actions.
 */
@Composable
internal fun GriefGuardQuarantineTraySheet(
    panicShield: GriefPanicShieldState,
    griefGuardState: GriefGuardState,
    onSetPanicShieldActive: (Boolean) -> Unit,
    onRestoreIncident: (UUID) -> Unit,
    onPromotePermanent: (GriefGuardIncident) -> Unit,
    onReportAbuse: (GriefGuardIncident) -> Unit,
    modifier: Modifier = Modifier,
    onUnblockAll: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = density.sectionSpacing)
            .testTag("grief_guard_quarantine_tray"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        val panicContainerColor = when {
            panicShield.active -> cs.errorContainer
            look.look.card == CardStyle.QUIET -> look.cardSurface
            else -> cs.surfaceContainerHigh
        }
        val isTransparentPanicCard = panicContainerColor == Color.Transparent || panicContainerColor.alpha == 0f
        ThemedCard(
            containerColor = panicContainerColor,
            contentColor = if (panicShield.active) cs.onErrorContainer else cs.onSurface,
            accentBarColor = if (panicShield.active) cs.error else cs.primary,
            contentPadding = PaddingValues(
                horizontal = when (look.look.card) {
                    CardStyle.RULE -> 2.dp
                    CardStyle.QUIET -> if (isTransparentPanicCard) 0.dp else density.cardPadding
                    else -> density.cardPadding
                },
                vertical = density.controlVerticalPadding,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.world_grief_guard_panic_toggle_title),
                summary = stringResource(R.string.world_grief_guard_panic_toggle_subtitle),
                checked = panicShield.active,
                onCheckedChange = onSetPanicShieldActive,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("grief_guard_tray_panic_switch"),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(
                title = stringResource(
                    R.string.world_grief_guard_incidents_header,
                    griefGuardState.incidents.size,
                ),
                modifier = Modifier.weight(1f),
            )
            ThemedButton(
                onClick = onUnblockAll,
                enabled = griefGuardState.activeIncidentCount > 0,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grief_guard_unblock_all_button"),
            ) {
                Text(
                    text = stringResource(R.string.world_grief_guard_action_unblock_all),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        if (griefGuardState.incidents.isEmpty()) {
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.world_grief_guard_incidents_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            }
        } else {
            for (incident in griefGuardState.incidents) {
                GriefGuardIncidentCard(
                    incident = incident,
                    onRestore = { onRestoreIncident(incident.targetId) },
                    onPromotePermanent = { onPromotePermanent(incident) },
                    onReportAbuse = { onReportAbuse(incident) },
                )
            }
        }
    }
}

@Composable
private fun GriefGuardIncidentCard(
    incident: GriefGuardIncident,
    onRestore: () -> Unit,
    onPromotePermanent: () -> Unit,
    onReportAbuse: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val displayTitle = incident.objectName
        ?: incident.offenderName
        ?: incident.targetId.toString().take(8)
    val offenderText = incident.offenderName ?: incident.offenderId?.toString()?.take(8) ?: "—"
    val locationText = ReportAbuseValidation.formatLocation(incident.regionName, incident.position)
    val statusText = when {
        incident.restored -> stringResource(R.string.world_grief_guard_status_restored)
        incident.promotedPermanent -> stringResource(R.string.world_grief_guard_status_permanent)
        else -> stringResource(R.string.world_grief_guard_status_temporary)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("grief_guard_incident_card_${incident.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${griefGuardReasonLabel(incident.reason)} • ${griefGuardDetailLabel(incident.detail)}",
                style = MaterialTheme.typography.bodySmall,
                color = if (incident.restored) cs.onSurfaceVariant else cs.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$offenderText • $locationText",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedButton(
                    onClick = onRestore,
                    enabled = !incident.restored,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grief_guard_restore_${incident.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.ResetUndo,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.world_grief_guard_action_restore),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                ThemedButton(
                    onClick = onPromotePermanent,
                    enabled = !incident.promotedPermanent,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grief_guard_blacklist_${incident.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.BlockBan,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.world_grief_guard_action_blacklist),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                ThemedButton(
                    onClick = onReportAbuse,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grief_guard_report_${incident.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.ReportAbuse,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.world_grief_guard_action_report_abuse),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}

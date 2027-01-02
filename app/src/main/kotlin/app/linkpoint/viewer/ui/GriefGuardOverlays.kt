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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardSpamChannel
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.VisualComfortMode
import app.linkpoint.core.scene.VisualComfortSettings
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.setVisualComfortMode
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionHeaderRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import java.util.UUID
import kotlin.math.roundToInt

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
    GriefGuardAnomalyKind.VISUAL_STROBE -> stringResource(R.string.world_grief_guard_reason_visual_strobe)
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

    is GriefGuardIncidentDetail.VisualStrobe -> {
        val formattedHz = LocaleFormatters.formatInteger(detail.flashHz.roundToInt().coerceAtLeast(1))
        stringResource(R.string.world_grief_guard_detail_visual_strobe, formattedHz)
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
    onPromoteWatchlist: (GriefGuardIncident) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val latestIncident = griefGuardState.latestBannerIncident
    val showPanicMode = panicShield.active

    val requestedContainerColor = if (showPanicMode) cs.errorContainer else cs.secondaryContainer
    val bannerContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = requestedContainerColor,
    )

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = requestedContainerColor,
        contentColor = if (showPanicMode) cs.onErrorContainer else cs.onSecondaryContainer,
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = look,
                defaultHorizontal = density.cardPadding,
                containerColor = bannerContainerColor,
            ),
            vertical = density.listSpacing,
        ),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("world_grief_guard_banner"),
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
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
                    if (GriefGuardCoordinator.resolveWatchlistOffenderId(latestIncident) != null) {
                        ThemedButton(
                            onClick = { onPromoteWatchlist(latestIncident) },
                            enabled = !latestIncident.promotedWatchlist,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_grief_guard_watchlist_button"),
                        ) {
                            Text(
                                text = stringResource(
                                    if (latestIncident.promotedWatchlist) {
                                        R.string.world_grief_guard_status_watchlisted
                                    } else {
                                        R.string.world_grief_guard_action_watchlist
                                    },
                                ),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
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
    onPromoteWatchlist: (GriefGuardIncident) -> Unit = {},
    onClipToEvidenceLocker: (GriefGuardIncident) -> Unit = {},
    onOpenEvidenceLocker: () -> Unit = {},
    evidenceDossierCount: Int = 0,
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
        val requestedPanicContainerColor = when {
            panicShield.active -> cs.errorContainer
            look.look.card == CardStyle.QUIET -> look.cardSurface
            else -> cs.surfaceContainerHigh
        }
        val effectivePanicContainerColor = resolveThemedSurfaceContainerColor(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.CARD,
            containerColor = requestedPanicContainerColor,
        )
        ThemedCard(
            containerColor = requestedPanicContainerColor,
            contentColor = if (panicShield.active) cs.onErrorContainer else cs.onSurface,
            accentBarColor = if (panicShield.active) cs.error else cs.primary,
            contentPadding = PaddingValues(
                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                    look = look,
                    defaultHorizontal = density.cardPadding,
                    containerColor = effectivePanicContainerColor,
                ),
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

        ThemedButton(
            onClick = onOpenEvidenceLocker,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("grief_guard_open_evidence_locker_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.ReportAbuse,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = if (evidenceDossierCount > 0) {
                    stringResource(R.string.evidence_locker_open_action_count, evidenceDossierCount)
                } else {
                    stringResource(R.string.evidence_locker_open_action)
                },
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
            )
        }

        ThemedSectionHeaderRow(
            title = stringResource(
                R.string.world_grief_guard_incidents_header,
                griefGuardState.incidents.size,
            ),
            horizontalSpacing = density.listSpacing,
            trailingAction = {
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
            },
        )

        if (griefGuardState.incidents.isEmpty()) {
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = stringResource(R.string.world_grief_guard_incidents_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                for (incident in griefGuardState.incidents) {
                    GriefGuardIncidentCard(
                        incident = incident,
                        onRestore = { onRestoreIncident(incident.targetId) },
                        onPromotePermanent = { onPromotePermanent(incident) },
                        onPromoteWatchlist = { onPromoteWatchlist(incident) },
                        onClipToEvidenceLocker = { onClipToEvidenceLocker(incident) },
                        onReportAbuse = { onReportAbuse(incident) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GriefGuardIncidentCard(
    incident: GriefGuardIncident,
    onRestore: () -> Unit,
    onPromotePermanent: () -> Unit,
    onPromoteWatchlist: () -> Unit,
    onClipToEvidenceLocker: () -> Unit,
    onReportAbuse: () -> Unit,
) {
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
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${griefGuardReasonLabel(incident.reason)} • ${griefGuardDetailLabel(incident.detail)}",
                style = MaterialTheme.typography.bodySmall,
                color = if (incident.restored) contentCs.onSurfaceVariant else contentCs.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$offenderText • $locationText",
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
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
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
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
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
                    )
                }
                if (GriefGuardCoordinator.resolveWatchlistOffenderId(incident) != null) {
                    ThemedButton(
                        onClick = onPromoteWatchlist,
                        enabled = !incident.promotedWatchlist,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grief_guard_watchlist_${incident.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Security,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(
                                if (incident.promotedWatchlist) {
                                    R.string.world_grief_guard_status_watchlisted
                                } else {
                                    R.string.world_grief_guard_action_watchlist
                                },
                            ),
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
                        )
                    }
                }
                ThemedButton(
                    onClick = onClipToEvidenceLocker,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grief_guard_clip_evidence_${incident.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Save,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.evidence_locker_clip_action),
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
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
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
                    )
                }
            }
        }
    }
}

/**
 * Compact Visual Comfort Shield sheet matching the approved Stitch design mockup:
 * - Header with title, subtitle, and close button
 * - 3-way segmented pill selector (Off / Comfort / Strict)
 * - Four individual shield switches (strobe rate cap, glare & bloom ceiling, smooth sky & lightning,
 *   auto-quarantine strobes)
 * - Footer action row with Open Quarantine Tray (count) and Panic Shield buttons
 */
@Composable
internal fun VisualComfortShieldSheet(
    settings: VisualComfortSettings,
    panicShieldActive: Boolean,
    activeQuarantineCount: Int,
    onSelectMode: (VisualComfortMode) -> Unit,
    onToggleStrobeRateCap: (Boolean) -> Unit,
    onToggleGlareCeiling: (Boolean) -> Unit,
    onToggleSmoothSkyLightning: (Boolean) -> Unit,
    onToggleAutoQuarantineStrobes: (Boolean) -> Unit,
    onOpenQuarantineTray: () -> Unit,
    onTogglePanicShield: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val effective = if (panicShieldActive) VisualComfortSettings.PANIC_SHIELD else settings

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = density.sectionSpacing)
            .testTag("visual_comfort_shield_sheet"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(R.string.world_visual_comfort_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                Text(
                    text = stringResource(R.string.world_visual_comfort_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            ThemedIconButton(
                onClick = onClose,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("visual_comfort_close_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(R.string.world_grief_guard_action_dismiss),
                )
            }
        }

        VisualComfortPresetSelector(
            selectedMode = effective.mode,
            onSelectMode = onSelectMode,
            modifier = Modifier.fillMaxWidth(),
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.world_visual_comfort_strobe_cap_title),
                summary = stringResource(
                    if (effective.freezeDiscreteTextureAnims) {
                        R.string.world_visual_comfort_strobe_cap_strict_summary
                    } else {
                        R.string.world_visual_comfort_strobe_cap_summary
                    },
                ),
                checked = effective.strobeRateCapEnabled,
                onCheckedChange = onToggleStrobeRateCap,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("visual_comfort_strobe_cap_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.world_visual_comfort_glare_ceiling_title),
                summary = stringResource(R.string.world_visual_comfort_glare_ceiling_summary),
                checked = effective.glareBloomCeilingEnabled,
                onCheckedChange = onToggleGlareCeiling,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("visual_comfort_glare_ceiling_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.world_visual_comfort_smooth_sky_title),
                summary = stringResource(R.string.world_visual_comfort_smooth_sky_summary),
                checked = effective.smoothSkyLightningEnabled,
                onCheckedChange = onToggleSmoothSkyLightning,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("visual_comfort_smooth_sky_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.world_visual_comfort_auto_quarantine_title),
                summary = stringResource(R.string.world_visual_comfort_auto_quarantine_summary),
                checked = effective.autoQuarantineStrobesEnabled,
                onCheckedChange = onToggleAutoQuarantineStrobes,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("visual_comfort_auto_quarantine_switch"),
            )
        }

        ThemedFlowActionRow(
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedButton(
                onClick = onOpenQuarantineTray,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("visual_comfort_open_quarantine_button"),
            ) {
                Text(
                    text = if (activeQuarantineCount > 0) {
                        stringResource(
                            R.string.world_visual_comfort_open_quarantine_tray_count,
                            activeQuarantineCount,
                        )
                    } else {
                        stringResource(R.string.world_visual_comfort_open_quarantine_tray)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onTogglePanicShield,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("visual_comfort_panic_shield_button"),
            ) {
                Text(
                    text = stringResource(
                        if (panicShieldActive) {
                            R.string.world_visual_comfort_panic_shield_on
                        } else {
                            R.string.world_visual_comfort_panic_shield
                        },
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun VisualComfortPresetSelector(
    selectedMode: VisualComfortMode,
    onSelectMode: (VisualComfortMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf(
        ThemedSegmentedOption(
            value = VisualComfortMode.OFF,
            label = stringResource(R.string.world_visual_comfort_preset_off),
            testTag = "visual_comfort_preset_off",
        ),
        ThemedSegmentedOption(
            value = VisualComfortMode.COMFORT,
            label = stringResource(R.string.world_visual_comfort_preset_comfort),
            testTag = "visual_comfort_preset_comfort",
        ),
        ThemedSegmentedOption(
            value = VisualComfortMode.STRICT,
            label = stringResource(R.string.world_visual_comfort_preset_strict),
            testTag = "visual_comfort_preset_strict",
        ),
    )
    ThemedSegmentedSelector(
        options = options,
        selectedValue = selectedMode,
        onSelect = onSelectMode,
        modifier = modifier.fillMaxWidth(),
        role = Role.RadioButton,
        fillMaxWidth = true,
        scrollable = false,
        minTouchTargetHeight = 48.dp,
        containerTestTag = "visual_comfort_preset_selector",
    )
}

@Composable
internal fun VisualComfortSettingsSection(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val visualComfortMode by host.visualComfortMode.collectAsStateWithLifecycle()
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        Text(
            text = stringResource(R.string.world_visual_comfort_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.world_visual_comfort_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        VisualComfortPresetSelector(
            selectedMode = visualComfortMode,
            onSelectMode = host::setVisualComfortMode,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.HypergridAuditIssue
import app.linkpoint.core.model.HypergridOutfitAuditResult
import app.linkpoint.core.model.HypergridSuitcaseAudit
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ExternalTeleportConfirmDialog(host: ViewerHost) {
    val pending by host.pendingTeleportPrompt.collectAsStateWithLifecycle()
    val dest = pending ?: return
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val scope = rememberCoroutineScope()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val gridCapabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val canTeleportLocation = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canTeleportLocation()
    }
    val canTeleport = PlacesUiLogic.canExecuteLocationTeleport(
        connectionState = sessionState,
        rlvaEnabled = rlvaEnabled,
        canTeleportLocation = canTeleportLocation,
    )
    val isOpenSimGrid = gridCapabilityProfile.platform == GridPlatform.OPENSIM ||
        gridCapabilityProfile.platform == GridPlatform.LOCAL
    val isCrossGridHop = remember(dest, activeGrid, isOpenSimGrid) {
        isOpenSimGrid && SlurlParser.isCrossGridDestination(
            destination = dest,
            activeLoginUrl = activeGrid.loginUrl,
            activeGridInfoUrl = activeGrid.gridInfoUrl,
        )
    }
    val hopAudit = remember(isCrossGridHop, inventory, dest.gridHost, gridCapabilityProfile.platform) {
        if (!isCrossGridHop) {
            null
        } else {
            HypergridSuitcaseAudit.auditCurrentOutfit(
                inventory = inventory,
                targetGridHost = dest.gridHost.orEmpty(),
                gridPlatform = gridCapabilityProfile.platform,
            )
        }
    }
    var savedToRecent by remember(dest) { mutableStateOf(false) }
    var copyingToSuitcase by remember(dest) { mutableStateOf(false) }
    var suitcaseCopyNotice by remember(dest) { mutableStateOf<String?>(null) }

    LaunchedEffect(dest, isCrossGridHop, isConnected) {
        if (isCrossGridHop && isConnected) {
            try {
                val _ = host.session.prefetchUnresolvedCurrentOutfitLinksAsync()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Unresolved links remain classified as UNRESOLVED_LINK in hopAudit.
            }
        }
    }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.shell_root_teleport_to_slurl),
        subtitle =
        dest.gridHost?.let {
            stringResource(FeatureWorldToolsR.string.shell_root_external_link_host, it)
        } ?: stringResource(FeatureWorldToolsR.string.shell_root_external_link),
        accentColor = if (hopAudit?.hasWarnings == true) cs.error else cs.primary,
        onDismissRequest = host::dismissPendingTeleport,
        modifier = Modifier.testTag("external_teleport_confirm_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = host::dismissPendingTeleport,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("external_teleport_cancel"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_login_cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = host::confirmPendingTeleport,
                enabled = canTeleport && !copyingToSuitcase,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("external_teleport_confirm"),
            ) {
                Text(
                    stringResource(
                        if (hopAudit?.hasWarnings == true) {
                            FeatureWorldToolsR.string.hypergrid_hop_teleport_anyway
                        } else {
                            ViewerResourceBridge.stringResByName("shell_root_teleport")
                        },
                    ),
                )
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = dest.toDisplayLabel(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentCs.primary,
        )
        if (!dest.gridHost.isNullOrBlank()) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.shell_root_grid_host, dest.gridHost.orEmpty()),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(FeatureWorldToolsR.string.shell_root_an_external_link_requested_an),
            style = MaterialTheme.typography.bodySmall,
            color = contentCs.onSurfaceVariant,
        )
        if (hopAudit != null && hopAudit.hasWarnings) {
            HypergridHopWarningCard(
                audit = hopAudit,
                copyingToSuitcase = copyingToSuitcase,
                suitcaseCopyNotice = suitcaseCopyNotice,
                onCopyEligibleToSuitcase = {
                    val eligible = hopAudit.eligibleForSuitcaseCopy
                    if (hopAudit.suitcaseFolderId == null || eligible.isEmpty() || copyingToSuitcase) {
                        return@HypergridHopWarningCard
                    }
                    copyingToSuitcase = true
                    suitcaseCopyNotice = null
                    scope.launch {
                        try {
                            val result = host.session.remediateCurrentOutfitForHypergridAsync(
                                targetGridHost = hopAudit.targetGridHost,
                            )
                            val unremediated = result.totalUnremediatedCount
                            suitcaseCopyNotice = when {
                                result.remediatedCount > 0 && unremediated > 0 ->
                                    ctx.getString(
                                        FeatureWorldToolsR.string.hypergrid_hop_remediation_partial_notice,
                                        LocaleFormatters.formatInteger(result.remediatedCount),
                                        LocaleFormatters.formatInteger(unremediated),
                                    )

                                result.remediatedCount > 0 ->
                                    ctx.getString(
                                        FeatureWorldToolsR.string.hypergrid_hop_copied_notice,
                                        LocaleFormatters.formatInteger(result.remediatedCount),
                                    )

                                unremediated > 0 ->
                                    ctx.getString(
                                        FeatureWorldToolsR.string.hypergrid_hop_remediation_failed_notice,
                                        LocaleFormatters.formatInteger(unremediated),
                                    )

                                else -> null
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            suitcaseCopyNotice = e.toUserFacingError(
                                context = ctx,
                                fallbackResId = ViewerResourceBridge.stringResByName("shell_dest_unknown_error"),
                                logTag = "HypergridSuitcase",
                            )
                        } finally {
                            copyingToSuitcase = false
                        }
                    }
                },
            )
        } else {
            suitcaseCopyNotice?.let { notice ->
                ThemedInlineStatusText(
                    text = notice,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.primary,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("hypergrid_copy_to_suitcase_notice"),
                )
            }
        }
        if (!isConnected) {
            ThemedInlineStatusText(
                text = stringResource(ViewerResourceBridge.stringResByName("shell_root_teleport_blocked_disconnected")),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("external_teleport_blocked_reason"),
            )
        } else if (!canTeleportLocation) {
            ThemedInlineStatusText(
                text = stringResource(ViewerResourceBridge.stringResByName("shell_root_teleport_blocked_rlva")),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("external_teleport_blocked_reason"),
            )
        }
        AdaptiveCardActionBar(
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
            actions = listOf(
                AdaptiveCardButtonAction(
                    label = stringResource(ViewerResourceBridge.stringResByName("shell_root_teleport_open_map")),
                    onClick = {
                        host.dismissPendingTeleport()
                        host.openLocationOnMap(dest)
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    testTag = "external_teleport_open_map",
                ),
                AdaptiveCardButtonAction(
                    label = stringResource(
                        if (savedToRecent) {
                            ViewerResourceBridge.stringResByName("shell_root_teleport_saved_recent")
                        } else {
                            ViewerResourceBridge.stringResByName("shell_root_teleport_save_recent")
                        },
                    ),
                    onClick = {
                        host.saveLandmarkDestination(dest)
                        savedToRecent = true
                    },
                    enabled = !savedToRecent,
                    variant = ThemedButtonVariant.OUTLINED,
                    testTag = "external_teleport_save_recent",
                ),
            ),
        )
    }
}

@Composable
fun HypergridHopWarningCard(
    audit: HypergridOutfitAuditResult,
    copyingToSuitcase: Boolean,
    suitcaseCopyNotice: String?,
    onCopyEligibleToSuitcase: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val eligibleCount = audit.eligibleForSuitcaseCopy.size
    val visibleFindings = audit.findings.take(5)
    val overflowCount = (audit.findings.size - visibleFindings.size).coerceAtLeast(0)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.errorContainer,
        contentColor = cs.onErrorContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag("hypergrid_hop_warning_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(FeatureWorldToolsR.string.hypergrid_hop_warning_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .linkpointHeading()
                        .testTag("hypergrid_hop_warning_title"),
                )
            }
            Text(
                text = stringResource(FeatureWorldToolsR.string.hypergrid_hop_warning_body, LocaleFormatters.isolateBidi(audit.targetGridHost)),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .linkpointAssertiveAlert()
                    .testTag("hypergrid_hop_warning_body"),
            )
            for (finding in visibleFindings) {
                val issueLabel = when {
                    HypergridAuditIssue.UNRESOLVED_LINK in finding.issues ->
                        stringResource(FeatureWorldToolsR.string.hypergrid_hop_issue_unresolved_link)

                    HypergridAuditIssue.OUTSIDE_SUITCASE in finding.issues &&
                        HypergridAuditIssue.MISSING_EXPORT_PERMISSION in finding.issues ->
                        stringResource(FeatureWorldToolsR.string.hypergrid_hop_issue_both)

                    HypergridAuditIssue.OUTSIDE_SUITCASE in finding.issues ->
                        stringResource(FeatureWorldToolsR.string.hypergrid_hop_issue_outside_suitcase)

                    else ->
                        stringResource(FeatureWorldToolsR.string.hypergrid_hop_issue_no_export)
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = finding.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = issueLabel,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            if (overflowCount > 0) {
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.hypergrid_hop_more_items,
                        LocaleFormatters.formatInteger(overflowCount),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (eligibleCount > 0 && audit.suitcaseFolderId != null) {
                ThemedButton(
                    onClick = onCopyEligibleToSuitcase,
                    enabled = !copyingToSuitcase,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("hypergrid_copy_to_suitcase_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.Package,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(density.listSpacing))
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.hypergrid_hop_copy_eligible,
                            LocaleFormatters.formatInteger(eligibleCount),
                        ),
                    )
                }
            }
            suitcaseCopyNotice?.let { notice ->
                ThemedInlineStatusText(
                    text = notice,
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalContentColor.current,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("hypergrid_copy_to_suitcase_notice"),
                )
            }
        }
    }
}

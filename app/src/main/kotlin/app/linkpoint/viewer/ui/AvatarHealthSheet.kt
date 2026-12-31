package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.AvatarHealthOutcome
import app.linkpoint.core.AvatarHealthSnapshot
import app.linkpoint.core.model.AttachmentResourcesReport
import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.viewer.CrowdDietPlan
import app.linkpoint.viewer.CrowdDietPreset
import app.linkpoint.viewer.CrowdDietSessionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.refreshSelfAvatarTextures
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTelemetryCard
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * In-world **Avatar Health** modal bottom sheet providing Firestorm / Official Second Life Viewer
 * parity for everyday avatar self-recovery without relogging:
 * - Live three-column diagnostic strip (Active animations, Animating objects, Captured controls)
 * - Five one-tap recovery rows (>= 48dp touch targets)
 * - Polite live-region status banner
 * - Full-width primary **Full Avatar Reset** action
 */
@Composable
fun AvatarHealthSheet(
    host: ViewerHost,
    onResetSkeleton: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    onOpenExperiences: () -> Unit = {
        onClose()
        host.requestAppNavigation(tab = "MORE", moreScreen = "EXPERIENCES")
    },
    onOpenAnimationExplorer: () -> Unit = {},
) {
    LocalOutfitsRecompositionObserver.current?.onAvatarHealthSheetComposed()
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isOutfitMutationBusy = InventoryActionLogic.isOutfitMutationBusy(isSessionOutfitMutationBusy, activeOutfitOperationFolderId)
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(isConnected, isOutfitMutationBusy)
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val hasAttachmentResourcesCap = !capabilities["AttachmentResources"].isNullOrBlank()
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val initialLocalProps = remember(host) { host.filterLocalAttachmentObjectProperties() }
    val localAttachmentProps by host.localAttachmentObjectProperties.collectAsStateWithLifecycle(initialValue = initialLocalProps)
    val scriptControls by host.session.scriptControls.collectAsStateWithLifecycle()
    val rendererSelfComplexity by host.selfAvatarComplexity.collectAsStateWithLifecycle()
    val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()
    val crowdDietState by host.crowdDietState.collectAsStateWithLifecycle()
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val isTryOnActive = tryOnSession != null
    val selfId = host.session.selfId
    val selfComplexity = remember(
        rendererSelfComplexity,
        selfAttachmentRevision,
        maxAvatarComplexity,
        localAttachmentProps,
        selfId,
    ) {
        host.resolveSelfAvatarComplexity(rendererSelfComplexity, localAttachmentProps)
    }
    var showAllComplexityAttachments by remember { mutableStateOf(false) }
    val snapshot = remember(appearanceRevision, scriptControls, connState) {
        if (isConnected) {
            runCatching { host.session.avatarHealthSnapshot() }.getOrElse { AvatarHealthSnapshot() }
        } else {
            AvatarHealthSnapshot()
        }
    }
    val skeletonResetStatus = stringResource(R.string.world_avatar_health_skeleton_reset_status)
    val offlineHint = stringResource(R.string.world_avatar_health_offline_hint)
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var pendingCharacterTestGender by remember { mutableStateOf<CharacterTestGender?>(null) }
    var saveBackupBeforeCharacterTest by remember { mutableStateOf(true) }
    var isCharacterTestRunning by remember { mutableStateOf(false) }
    val canRunCharacterTest = canMutateOutfit &&
        !isTryOnActive &&
        !crowdDietState.active &&
        !crowdDietState.isBusy &&
        !isCharacterTestRunning
    fun setRecoveryStatus(message: String) {
        statusMessage = message
        statusIsError = false
    }
    var scriptsState by remember {
        mutableStateOf<ResourceLoadState<AttachmentResourcesReport>>(
            if (!isConnected || !hasAttachmentResourcesCap) {
                ResourceLoadState.Unavailable
            } else {
                ResourceLoadState.Idle
            },
        )
    }

    fun refreshAttachmentScripts() {
        if (!isConnected || !hasAttachmentResourcesCap) {
            scriptsState = ResourceLoadState.Unavailable
            return
        }
        scriptsState = ResourceLoadState.Loading
        scope.launch {
            scriptsState = try {
                host.session.requestAttachmentResources().toResourceLoadState(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ResourceLoadState.Error(e.toUserFacingError(context))
            }
        }
    }

    LaunchedEffect(isConnected, hasAttachmentResourcesCap) {
        refreshAttachmentScripts()
    }

    val loadedScriptsReport = (scriptsState as? ResourceLoadState.Loaded)?.data
    val crowdDietPlan = remember(
        crowdDietState.preset,
        selfComplexity,
        loadedScriptsReport,
        appearanceRevision,
    ) {
        host.computeCrowdDietPlan(
            preset = crowdDietState.preset,
            complexityReport = selfComplexity,
            scriptReport = loadedScriptsReport,
        )
    }
    val rlvaLockedLocalIds = remember(crowdDietPlan) {
        crowdDietPlan.lockedCandidates.mapNotNull { it.localId }.toSet()
    }
    val rlvaLockedItemIds = remember(crowdDietPlan) {
        crowdDietPlan.lockedCandidates.mapNotNull { it.itemId }.toSet()
    }

    ThemedToolPanel(
        title = stringResource(R.string.world_avatar_health_title),
        accentColor = cs.primary,
        onClose = onClose,
        closeTestTag = "avatar_health_close_button",
        closeContentDescription = stringResource(R.string.world_avatar_health_close_cd),
        scrollableBody = true,
        embeddedInSheet = embeddedInSheet,
        headerActions = {
            Icon(
                imageVector = LinkpointIcons.Status.HealthSafety,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
        },
        modifier = modifier.testTag("avatar_health_sheet"),
    ) {
        // Three-column live diagnostic strip
        ThemedTelemetryCard(
            containerColor = cs.surfaceContainer,
            accentColor = cs.primary,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("avatar_health_diagnostic_strip"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AvatarHealthDiagnosticCell(
                    count = snapshot.activeAnimationCount,
                    label = pluralStringResource(
                        R.plurals.world_avatar_health_active_animations,
                        snapshot.activeAnimationCount,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("avatar_health_active_anims_count"),
                )
                ThemedVerticalDivider(
                    modifier = Modifier.fillMaxHeight(),
                )
                AvatarHealthDiagnosticCell(
                    count = snapshot.animatingObjectCount,
                    label = pluralStringResource(
                        R.plurals.world_avatar_health_animating_objects,
                        snapshot.animatingObjectCount,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("avatar_health_animating_objects_count"),
                )
                ThemedVerticalDivider(
                    modifier = Modifier.fillMaxHeight(),
                )
                AvatarHealthDiagnosticCell(
                    count = snapshot.capturedControlCount,
                    label = pluralStringResource(
                        R.plurals.world_avatar_health_captured_controls,
                        snapshot.capturedControlCount,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("avatar_health_captured_controls_count"),
                )
            }
        }

        // Recovery action rows
        Column(modifier = Modifier.fillMaxWidth()) {
            AvatarHealthActionRow(
                icon = LinkpointIcons.Avatar.Animation,
                title = stringResource(R.string.world_avatar_health_animation_explorer_title),
                subtitle = stringResource(R.string.world_avatar_health_animation_explorer_subtitle),
                onClick = onOpenAnimationExplorer,
                modifier = Modifier.testTag("avatar_health_open_animation_explorer"),
            )
            ThemedHorizontalDivider()
            AvatarHealthActionRow(
                icon = LinkpointIcons.Media.PauseCircle,
                title = stringResource(R.string.world_avatar_health_stop_anims_title),
                subtitle = stringResource(R.string.world_avatar_health_stop_anims_subtitle),
                onClick = { setRecoveryStatus(host.stopAvatarAnimationsForRecovery().formatLocalized(context)) },
                modifier = Modifier.testTag("avatar_health_stop_anims"),
            )
            ThemedHorizontalDivider()
            AvatarHealthActionRow(
                icon = LinkpointIcons.System.LockReset,
                title = stringResource(R.string.world_avatar_health_stop_revoke_title),
                subtitle = stringResource(R.string.world_avatar_health_stop_revoke_subtitle),
                onClick = { setRecoveryStatus(host.stopAnimationsAndRevokeForRecovery().formatLocalized(context)) },
                modifier = Modifier.testTag("avatar_health_stop_and_revoke"),
            )
            ThemedHorizontalDivider()
            AvatarHealthActionRow(
                icon = LinkpointIcons.Avatar.Stand,
                title = stringResource(R.string.world_avatar_health_reset_skeleton_title),
                subtitle = stringResource(R.string.world_avatar_health_reset_skeleton_subtitle),
                onClick = {
                    onResetSkeleton()
                    setRecoveryStatus(skeletonResetStatus)
                },
                modifier = Modifier.testTag("avatar_health_reset_skeleton"),
            )
            ThemedHorizontalDivider()
            AvatarHealthActionRow(
                icon = LinkpointIcons.Status.Loading,
                title = stringResource(R.string.world_avatar_health_refresh_attachments_title),
                subtitle = stringResource(R.string.world_avatar_health_refresh_attachments_subtitle),
                onClick = { setRecoveryStatus(host.refreshAttachmentsForRecovery().formatLocalized(context)) },
                modifier = Modifier.testTag("avatar_health_refresh_attachments"),
            )
            ThemedHorizontalDivider()
            AvatarHealthRefreshTexturesRow(
                host = host,
                isConnected = isConnected,
                offlineHint = offlineHint,
                onStatus = { message, isError ->
                    statusMessage = message
                    statusIsError = isError
                },
            )
            ThemedHorizontalDivider()
            AvatarHealthActionRow(
                icon = LinkpointIcons.Action.AutoFix,
                title = stringResource(R.string.world_avatar_health_force_appearance_title),
                subtitle = stringResource(R.string.world_avatar_health_force_appearance_subtitle),
                onClick = { setRecoveryStatus(host.forceAppearanceUpdateForRecovery().formatLocalized(context)) },
                modifier = Modifier.testTag("avatar_health_force_appearance"),
            )
            ThemedHorizontalDivider()
            AvatarHealthActionRow(
                icon = LinkpointIcons.System.Security,
                title = stringResource(R.string.world_avatar_health_experiences_title),
                subtitle = stringResource(R.string.world_avatar_health_experiences_subtitle),
                onClick = onOpenExperiences,
                modifier = Modifier.testTag("avatar_health_open_experiences"),
            )
        }

        // Live status announcement
        val displayStatus = statusMessage ?: if (!isConnected) offlineHint else null
        val displayStatusIsError = if (statusMessage != null) statusIsError else !isConnected
        if (displayStatus != null) {
            ThemedInlineStatusBanner(
                message = displayStatus,
                tone = if (displayStatusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.labelMedium,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                    .testTag("avatar_health_status"),
            )
        }

        // Show Friends Only crowd-control toggle
        ThemedCard(
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.avatar_render_settings_show_friends_only_title),
                summary = stringResource(R.string.avatar_render_settings_show_friends_only_summary),
                checked = renderFriendsOnly,
                onCheckedChange = host::setRenderFriendsOnly,
                modifier = Modifier.testTag("avatar_health_show_friends_only_toggle"),
            )
        }

        // Reversible Crowd Diet card
        AvatarHealthCrowdDietCard(
            crowdDietState = crowdDietState,
            plan = crowdDietPlan,
            canMutateOutfit = canMutateOutfit,
            isTryOnActive = isTryOnActive,
            onSelectPreset = host::selectCrowdDietPreset,
            onStartCrowdDiet = {
                scope.launch {
                    val _ = host.startCrowdDiet(
                        preset = crowdDietState.preset,
                        complexityReport = selfComplexity,
                        scriptReport = loadedScriptsReport,
                    )
                    if (isConnected && hasAttachmentResourcesCap) {
                        refreshAttachmentScripts()
                    }
                }
            },
            onRestoreOutfit = {
                scope.launch {
                    val _ = host.restoreCrowdDietOutfit()
                    if (isConnected && hasAttachmentResourcesCap) {
                        refreshAttachmentScripts()
                    }
                }
            },
        )

        // Self Avatar Complexity (ARC) breakdown & one-tap detach
        ThemedTelemetryCard(
            containerColor = cs.surfaceContainerLow,
            accentColor = cs.primary,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("avatar_health_complexity_section"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.world_avatar_health_complexity_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                val complexityReport = selfComplexity
                if (complexityReport == null) {
                    Text(
                        text = stringResource(R.string.world_avatar_health_complexity_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("avatar_health_complexity_status"),
                    )
                } else {
                    SelfAvatarComplexityMetricsContent(
                        report = complexityReport,
                        maxAvatarComplexity = maxAvatarComplexity,
                        modifier = Modifier.testTag("avatar_health_complexity_summary"),
                        containerSurface = cs.surfaceContainerLow,
                    )
                    val entries = complexityReport.attachments
                    if (crowdDietState.active && crowdDietState.shedItems.isNotEmpty()) {
                        for ((shedIdx, shedItem) in crowdDietState.shedItems.withIndex()) {
                            if (shedIdx > 0) {
                                ThemedHorizontalDivider()
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointLook.current.densityTokens.microSpacing)
                                    .testTag("avatar_health_crowd_diet_shed_row_${shedItem.itemId ?: shedItem.localId ?: shedIdx}"),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = shedItem.name.ifBlank { stringResource(R.string.enum_attachment_point_generic) },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (shedItem.pointLabel.isNotBlank()) {
                                            stringResource(
                                                R.string.crowd_diet_shed_row_metrics,
                                                shedItem.pointLabel,
                                                formatArcInteger(shedItem.arcScore),
                                                formatArcInteger(shedItem.scriptMemoryKb.toInt()),
                                            )
                                        } else {
                                            stringResource(
                                                R.string.crowd_diet_shed_row_metrics_no_point,
                                                formatArcInteger(shedItem.arcScore),
                                                formatArcInteger(shedItem.scriptMemoryKb.toInt()),
                                            )
                                        },
                                        style = MaterialTheme.typography.labelSmall.withTelemetryTabularMono(),
                                        color = cs.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.crowd_diet_row_shed),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                        if (entries.isNotEmpty()) {
                            ThemedHorizontalDivider()
                        }
                    }
                    if (entries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.world_avatar_health_complexity_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("avatar_health_complexity_status"),
                        )
                    } else {
                        val visibleEntries = if (showAllComplexityAttachments || entries.size <= 5) {
                            entries
                        } else {
                            entries.take(5)
                        }
                        val inventory by host.session.inventory.collectAsStateWithLifecycle()
                        val detachLabel = stringResource(R.string.world_avatar_health_complexity_detach)
                        for ((idx, entry) in visibleEntries.withIndex()) {
                            if (idx > 0) {
                                ThemedHorizontalDivider()
                            }
                            val fallbackAttachmentLabel = stringResource(R.string.enum_attachment_point_generic)
                            val resolvedName = resolveComplexityAttachmentName(
                                entry = entry,
                                host = host,
                                inv = inventory,
                                pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(context) },
                                fallbackAttachmentLabel = fallbackAttachmentLabel,
                            )
                            val pointLabel = if (entry.attachmentPoint > 0) {
                                attachmentPointLabelUiText(entry.attachmentPoint).asString()
                            } else {
                                ""
                            }
                            val metricsLine = if (pointLabel.isNotBlank()) {
                                stringResource(
                                    R.string.world_avatar_health_complexity_entry_point_metrics,
                                    pointLabel,
                                    formatArcInteger(entry.score),
                                    formatArcInteger(entry.triangleEstimate),
                                )
                            } else {
                                stringResource(
                                    R.string.world_avatar_health_complexity_entry_metrics,
                                    formatArcInteger(entry.score),
                                    formatArcInteger(entry.triangleEstimate),
                                )
                            }
                            val isHeavy = isHeavyAttachmentComplexity(entry.score, maxAvatarComplexity)
                            val isRlvaLocked = entry.localId in rlvaLockedLocalIds ||
                                (entry.attachItemId != null && entry.attachItemId in rlvaLockedItemIds)
                            val detachCd = AccessibleControlsDefaults.formatEntityActionLabel(detachLabel, resolvedName)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .testTag("avatar_health_complexity_row_${entry.localId}"),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = resolvedName,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = metricsLine,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = if (isHeavy) cs.secondary else cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isRlvaLocked) {
                                    Text(
                                        text = stringResource(R.string.crowd_diet_row_rlva_locked),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = cs.outline,
                                        modifier = Modifier.testTag("avatar_health_complexity_rlva_locked_${entry.localId}"),
                                    )
                                } else {
                                    ThemedButton(
                                        onClick = {
                                            if (!canMutateOutfit) return@ThemedButton
                                            val pointNameLower = pointLabel.lowercase()
                                            val attachId = entry.attachItemId
                                            val res = if (attachId != null) {
                                                host.session.detachInventoryItemResult(
                                                    attachId,
                                                    pointNameLower.ifEmpty {
                                                        host.session.resolveAttachmentPointName(attachId).orEmpty()
                                                    },
                                                )
                                            } else {
                                                host.session.detachWornObjectResult(entry.localId, pointNameLower)
                                            }
                                            val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, res) {
                                                ctx.getString(R.string.outfits_item_detached, resolvedName)
                                            }
                                            statusMessage = outcome.message
                                            statusIsError = outcome.isError
                                        },
                                        enabled = canMutateOutfit,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .semantics { contentDescription = detachCd }
                                            .testTag("avatar_health_complexity_detach_${entry.localId}"),
                                    ) {
                                        Text(detachLabel)
                                    }
                                }
                            }
                        }
                        if (entries.size > 5) {
                            ThemedButton(
                                onClick = { showAllComplexityAttachments = !showAllComplexityAttachments },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("avatar_health_complexity_toggle_all"),
                            ) {
                                Text(
                                    text = if (showAllComplexityAttachments) {
                                        stringResource(R.string.world_avatar_health_complexity_show_less)
                                    } else {
                                        stringResource(R.string.world_avatar_health_complexity_show_all, entries.size)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Worn attachment script memory (AttachmentResources capability)
        ThemedTelemetryCard(
            containerColor = cs.surfaceContainerLow,
            accentColor = cs.primary,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("avatar_health_scripts_section"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.world_avatar_health_scripts_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedButton(
                        onClick = ::refreshAttachmentScripts,
                        enabled = scriptsState !is ResourceLoadState.Loading,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("avatar_health_scripts_refresh"),
                    ) {
                        Text(stringResource(R.string.world_avatar_health_scripts_refresh))
                    }
                }

                when (val currentScripts = scriptsState) {
                    ResourceLoadState.Idle,
                    ResourceLoadState.Loading,
                    -> {
                        Text(
                            text = stringResource(R.string.world_avatar_health_scripts_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("avatar_health_scripts_status"),
                        )
                    }

                    ResourceLoadState.Unavailable -> {
                        Text(
                            text = stringResource(R.string.world_avatar_health_scripts_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("avatar_health_scripts_status"),
                        )
                    }

                    is ResourceLoadState.Error -> {
                        Text(
                            text = stringResource(R.string.world_avatar_health_scripts_error, currentScripts.message),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("avatar_health_scripts_status"),
                        )
                    }

                    is ResourceLoadState.Loaded -> {
                        val report = currentScripts.data
                        val summaryLine =
                            if (report.summary.availableMemoryKb != null) {
                                stringResource(
                                    R.string.world_avatar_health_scripts_summary_with_limit,
                                    report.summary.usedMemoryKb.toString(),
                                    report.summary.availableMemoryKb.toString(),
                                    report.summary.usedUrls.toString(),
                                )
                            } else {
                                stringResource(
                                    R.string.world_avatar_health_scripts_summary,
                                    report.summary.usedMemoryKb.toString(),
                                    report.summary.usedUrls.toString(),
                                )
                            }
                        Text(
                            text = summaryLine,
                            style = MaterialTheme.typography.labelMedium.withTelemetryTabularMono(),
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
                            modifier = Modifier.testTag("avatar_health_scripts_summary"),
                        )
                        if (report.attachments.isEmpty()) {
                            Text(
                                text = stringResource(R.string.world_avatar_health_scripts_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier
                                    .linkpointPoliteStatus()
                                    .testTag("avatar_health_scripts_status"),
                            )
                        } else {
                            for ((idx, entry) in report.attachments.withIndex()) {
                                if (idx > 0) {
                                    ThemedHorizontalDivider()
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                                    ) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (entry.attachmentPoint.isNotBlank()) {
                                            Text(
                                                text = entry.attachmentPoint,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Text(
                                        text = stringResource(
                                            R.string.world_avatar_health_scripts_entry_metrics,
                                            entry.memoryKb.toString(),
                                            entry.urls.toString(),
                                        ),
                                        style = MaterialTheme.typography.labelSmall.withTelemetryTabularMono(),
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Character Test (Default Avatar) COF reset card
        AvatarHealthCharacterTestCard(
            enabled = canRunCharacterTest,
            disabledHint = when {
                isCharacterTestRunning -> stringResource(R.string.world_avatar_health_character_test_busy_hint)
                !isConnected -> stringResource(R.string.world_avatar_health_character_test_offline_hint)
                isTryOnActive -> stringResource(R.string.world_avatar_health_character_test_try_on_hint)
                crowdDietState.active || crowdDietState.isBusy -> stringResource(R.string.world_avatar_health_character_test_crowd_diet_hint)
                isOutfitMutationBusy -> stringResource(R.string.world_avatar_health_character_test_outfit_busy_hint)
                else -> null
            },
            onRequestCharacterTest = { gender ->
                saveBackupBeforeCharacterTest = true
                pendingCharacterTestGender = gender
            },
        )

        // Primary Full Avatar Reset CTA
        ThemedButton(
            onClick = { setRecoveryStatus(host.fullAvatarResetForRecovery(onResetSkeleton = onResetSkeleton).formatLocalized(context)) },
            variant = ThemedButtonVariant.PRIMARY,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("avatar_health_full_reset"),
        ) {
            Text(
                text = stringResource(R.string.world_avatar_health_full_reset_button),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(4.dp))
    }

    pendingCharacterTestGender?.let { targetGender ->
        AvatarHealthCharacterTestConfirmDialog(
            gender = targetGender,
            saveBackupFirst = saveBackupBeforeCharacterTest,
            onSaveBackupChanged = { saveBackupBeforeCharacterTest = it },
            onDismiss = { pendingCharacterTestGender = null },
            onConfirm = {
                val shouldBackup = saveBackupBeforeCharacterTest
                pendingCharacterTestGender = null
                isCharacterTestRunning = true
                statusMessage = AvatarHealthOutcome.CharacterTestInProgress(targetGender).formatLocalized(context)
                statusIsError = false
                scope.launch {
                    try {
                        val result = host.runCharacterTestForRecovery(
                            gender = targetGender,
                            saveBackupFirst = shouldBackup,
                            onResetSkeleton = onResetSkeleton,
                        )
                        statusMessage = result.formatLocalized(context)
                        statusIsError = !result.success
                        if (isConnected && hasAttachmentResourcesCap && result.success) {
                            refreshAttachmentScripts()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        statusMessage = e.toUserFacingError(context)
                        statusIsError = true
                    } finally {
                        isCharacterTestRunning = false
                    }
                }
            },
        )
    }
}

@Composable
private fun AvatarHealthDiagnosticCell(
    count: Int,
    label: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val monoFont = LocalLinkpointLook.current.monoFontFamily
    val countSpanStyle = SpanStyle(
        color = cs.primary,
        fontWeight = FontWeight.SemiBold,
        fontFamily = monoFont,
        fontFeatureSettings = "tnum",
    )
    Text(
        text = buildAnnotatedString {
            withStyle(countSpanStyle) {
                append(count.toString())
            }
            append(' ')
            append(label)
        },
        style = MaterialTheme.typography.labelSmall.withTelemetryTabularMono(),
        color = cs.onSurface,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun AvatarHealthRefreshTexturesRow(
    host: ViewerHost,
    isConnected: Boolean,
    offlineHint: String,
    onStatus: (message: String, isError: Boolean) -> Unit,
) {
    val context = LocalContext.current
    AvatarHealthActionRow(
        icon = LinkpointIcons.Action.Refresh,
        title = stringResource(R.string.world_avatar_health_refresh_textures_title),
        subtitle = stringResource(R.string.world_avatar_health_refresh_textures_subtitle),
        onClick = {
            if (!isConnected) {
                onStatus(offlineHint, true)
            } else {
                val count = host.refreshSelfAvatarTextures()
                val msg = if (count > 0) {
                    context.resources.getQuantityString(R.plurals.world_action_status_textures_refreshed, count, count)
                } else {
                    context.getString(R.string.world_action_status_no_textures_to_refresh)
                }
                onStatus(msg, false)
            }
        },
        modifier = Modifier.testTag("avatar_health_refresh_textures"),
    )
}

@Composable
private fun AvatarHealthActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val cardShape = LocalLinkpointLook.current.cardShape
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(cardShape)
            .audioClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun resolveComplexityAttachmentName(
    entry: AttachmentComplexity,
    host: ViewerHost,
    inv: InventoryState,
    pointLabelResolver: (Int) -> String = { pt -> attachmentPointLabel(context = null, pointId = pt) },
    fallbackAttachmentLabel: String = "Attachment",
): String {
    entry.displayName?.takeIf { it.isNotBlank() }?.let { return it }
    host.session.objectPropertiesFor(entry.localId, entry.fullId)?.name?.takeIf { it.isNotBlank() }?.let { return it }
    entry.attachItemId?.let { itemId ->
        inv.findItem(itemId)?.let { item ->
            inv.resolveItem(item).name.ifBlank { item.name }.takeIf { it.isNotBlank() }?.let { return it }
        }
    }
    return if (entry.attachmentPoint > 0) {
        pointLabelResolver(entry.attachmentPoint)
    } else {
        fallbackAttachmentLabel
    }
}

@Composable
internal fun AvatarHealthCrowdDietCard(
    crowdDietState: CrowdDietSessionState,
    plan: CrowdDietPlan,
    canMutateOutfit: Boolean,
    isTryOnActive: Boolean,
    onSelectPreset: (CrowdDietPreset) -> Unit,
    onStartCrowdDiet: () -> Unit,
    onRestoreOutfit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val accentColor = if (crowdDietState.active) cs.secondary else cs.primary

    ThemedTelemetryCard(
        containerColor = cs.surfaceContainerLow,
        accentColor = accentColor,
        modifier = modifier
            .fillMaxWidth()
            .testTag("avatar_health_crowd_diet_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.crowd_diet_card_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                if (crowdDietState.active) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = cs.secondaryContainer,
                        shape = LocalLinkpointLook.current.chipShape,
                        modifier = Modifier.testTag("avatar_health_crowd_diet_active_badge"),
                    ) {
                        Text(
                            text = stringResource(R.string.crowd_diet_active_badge),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSecondaryContainer,
                            modifier = Modifier.padding(
                                horizontal = densityTokens.listSpacing,
                                vertical = densityTokens.microSpacing,
                            ),
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.crowd_diet_card_description),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    selected = crowdDietState.preset == CrowdDietPreset.UNDER_80K_ARC,
                    enabled = !crowdDietState.isBusy,
                    onClick = { onSelectPreset(CrowdDietPreset.UNDER_80K_ARC) },
                    label = {
                        Text(
                            text = stringResource(R.string.crowd_diet_preset_arc),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                        .testTag("avatar_health_crowd_diet_preset_arc"),
                )
                ThemedChip(
                    selected = crowdDietState.preset == CrowdDietPreset.TRIM_HEAVY_SCRIPTS,
                    enabled = !crowdDietState.isBusy,
                    onClick = { onSelectPreset(CrowdDietPreset.TRIM_HEAVY_SCRIPTS) },
                    label = {
                        Text(
                            text = stringResource(R.string.crowd_diet_preset_scripts),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                        .testTag("avatar_health_crowd_diet_preset_scripts"),
                )
            }

            val currentArc = plan.currentArc
            val targetArc = plan.preset.targetArc
            val summaryText = if (crowdDietState.active) {
                if (currentArc != null && currentArc > 0) {
                    pluralStringResource(
                        R.plurals.crowd_diet_active_summary,
                        crowdDietState.shedCount,
                        formatArcInteger(currentArc),
                        formatArcInteger(targetArc),
                        crowdDietState.shedCount,
                    )
                } else {
                    pluralStringResource(
                        R.plurals.crowd_diet_active_summary_no_arc,
                        crowdDietState.shedCount,
                        crowdDietState.shedCount,
                    )
                }
            } else if (plan.candidatesToShed.isEmpty() && plan.exceedsSelectedTarget) {
                stringResource(R.string.crowd_diet_notice_no_reversible_items)
            } else if (plan.candidatesToShed.isEmpty()) {
                stringResource(
                    R.string.crowd_diet_preview_on_target,
                    formatArcInteger(currentArc ?: 0),
                    formatArcInteger(targetArc),
                )
            } else if (
                crowdDietState.preset == CrowdDietPreset.TRIM_HEAVY_SCRIPTS &&
                plan.estimatedScriptMemorySavedKb > 0L
            ) {
                pluralStringResource(
                    R.plurals.crowd_diet_preview_scripts_summary,
                    plan.candidatesToShed.size,
                    plan.candidatesToShed.size,
                    formatArcInteger(plan.estimatedScriptMemorySavedKb.toInt()),
                )
            } else {
                pluralStringResource(
                    R.plurals.crowd_diet_preview_arc_summary,
                    plan.candidatesToShed.size,
                    plan.candidatesToShed.size,
                    formatArcInteger(plan.projectedArc ?: currentArc ?: 0),
                    formatArcInteger(targetArc),
                )
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelSmall.withTelemetryTabularMono(),
                color = if (crowdDietState.active) cs.secondary else cs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("avatar_health_crowd_diet_summary"),
            )

            if (isTryOnActive && !crowdDietState.active) {
                Text(
                    text = stringResource(R.string.crowd_diet_notice_try_on_active),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.error,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("avatar_health_crowd_diet_try_on_hint"),
                )
            }

            val noticeText = crowdDietState.lastNotice?.asString()
            if (!noticeText.isNullOrBlank()) {
                Text(
                    text = noticeText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (crowdDietState.lastNoticeIsError) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("avatar_health_crowd_diet_notice"),
                )
            }

            if (crowdDietState.active) {
                ThemedButton(
                    onClick = onRestoreOutfit,
                    variant = ThemedButtonVariant.PRIMARY,
                    enabled = canMutateOutfit && !crowdDietState.isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                        .testTag("avatar_health_crowd_diet_restore"),
                ) {
                    Text(
                        text = stringResource(R.string.crowd_diet_restore_button, crowdDietState.shedCount),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                ThemedButton(
                    onClick = onStartCrowdDiet,
                    variant = ThemedButtonVariant.PRIMARY,
                    enabled = canMutateOutfit && !isTryOnActive && !crowdDietState.isBusy && plan.candidatesToShed.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                        .testTag("avatar_health_crowd_diet_start"),
                ) {
                    Text(
                        text = stringResource(R.string.crowd_diet_start_button),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AvatarHealthCharacterTestCard(
    enabled: Boolean,
    disabledHint: String?,
    onRequestCharacterTest: (CharacterTestGender) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens

    ThemedTelemetryCard(
        containerColor = cs.surfaceContainer,
        accentColor = cs.primary,
        modifier = modifier
            .fillMaxWidth()
            .testTag("avatar_health_character_test_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.world_avatar_health_character_test_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            Text(
                text = stringResource(R.string.world_avatar_health_character_test_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                maxItemsInEachRow = 2,
            ) {
                ThemedButton(
                    onClick = { onRequestCharacterTest(CharacterTestGender.MALE) },
                    variant = ThemedButtonVariant.OUTLINED,
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                        .testTag("avatar_health_character_test_male"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.Profile,
                            contentDescription = null,
                            tint = if (enabled) cs.primary else cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.world_avatar_health_character_test_male),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                ThemedButton(
                    onClick = { onRequestCharacterTest(CharacterTestGender.FEMALE) },
                    variant = ThemedButtonVariant.OUTLINED,
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                        .testTag("avatar_health_character_test_female"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.Face,
                            contentDescription = null,
                            tint = if (enabled) cs.primary else cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.world_avatar_health_character_test_female),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
            if (!disabledHint.isNullOrBlank()) {
                Text(
                    text = disabledHint,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("avatar_health_character_test_hint"),
                )
            }
        }
    }
}

@Composable
internal fun AvatarHealthCharacterTestConfirmDialog(
    gender: CharacterTestGender,
    saveBackupFirst: Boolean,
    onSaveBackupChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val titleRes = when (gender) {
        CharacterTestGender.MALE -> R.string.world_avatar_health_character_test_confirm_title_male
        CharacterTestGender.FEMALE -> R.string.world_avatar_health_character_test_confirm_title_female
    }
    val bodyRes = when (gender) {
        CharacterTestGender.MALE -> R.string.world_avatar_health_character_test_confirm_body_male
        CharacterTestGender.FEMALE -> R.string.world_avatar_health_character_test_confirm_body_female
    }

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("avatar_health_character_test_dialog"),
        title = {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(bodyRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedHorizontalDivider()
                ThemedSwitchRow(
                    title = stringResource(R.string.world_avatar_health_character_test_backup_title),
                    summary = stringResource(R.string.world_avatar_health_character_test_backup_summary),
                    checked = saveBackupFirst,
                    onCheckedChange = onSaveBackupChanged,
                    modifier = Modifier.testTag("avatar_health_character_test_backup_toggle"),
                )
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .testTag("avatar_health_character_test_cancel"),
            ) {
                Text(text = stringResource(R.string.world_avatar_health_character_test_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .testTag("avatar_health_character_test_confirm"),
            ) {
                Text(
                    text = stringResource(R.string.world_avatar_health_character_test_confirm),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
    )
}

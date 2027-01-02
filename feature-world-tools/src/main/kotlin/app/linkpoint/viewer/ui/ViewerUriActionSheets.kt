package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.viewer.PendingObjectImInfo
import app.linkpoint.viewer.PendingUriAgentAction
import app.linkpoint.viewer.UriClassifiedInspectorState
import app.linkpoint.viewer.UriEventInspectorState
import app.linkpoint.viewer.UriExperienceInspectorState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun UriAgentActionConfirmSheetHost(host: ViewerHost) {
    val pending by host.pendingAgentActionPrompt.collectAsStateWithLifecycle()
    val prompt = pending ?: return
    val avatarNames by host.session.avatarNames.collectAsStateWithLifecycle()
    val displayNameFormat by host.session.displayNameFormat.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val agentPos by host.session.agentPosition.collectAsStateWithLifecycle()
    val residentFallback = stringResource(ViewerResourceBridge.stringResByName("uri_agent_confirm_resident_fallback", "Resident"))
    val targetName =
        avatarNames[prompt.agentId]?.format(displayNameFormat)?.takeIf { it.isNotBlank() }
            ?: host.session.knownName(prompt.agentId)?.takeIf { it.isNotBlank() }
            ?: residentFallback
    val currentLocationLabel =
        region?.name?.takeIf { it.isNotBlank() }?.let { regionName ->
            val x = agentPos?.x?.toInt()?.coerceIn(0, 255) ?: SlurlParser.DEFAULT_X
            val y = agentPos?.y?.toInt()?.coerceIn(0, 255) ?: SlurlParser.DEFAULT_Y
            val z = agentPos?.z?.toInt()?.coerceIn(0, 4095) ?: SlurlParser.DEFAULT_Z
            "$regionName ($x, $y, $z)"
        }

    UriAgentActionConfirmSheet(
        prompt = prompt,
        targetName = targetName,
        currentLocationLabel = currentLocationLabel,
        onDismiss = host::dismissPendingAgentAction,
        onConfirm = host::confirmPendingAgentAction,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UriAgentActionConfirmSheet(
    prompt: PendingUriAgentAction,
    targetName: String,
    currentLocationLabel: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val isDestructive =
        prompt.verb == ViewerAgentVerb.REMOVE_FRIEND || prompt.verb == ViewerAgentVerb.MUTE

    val title =
        when (prompt.verb) {
            ViewerAgentVerb.PAY -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_pay_title)
            ViewerAgentVerb.OFFER_TELEPORT -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_offer_tp_title)
            ViewerAgentVerb.REQUEST_FRIEND -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_add_friend_title)
            ViewerAgentVerb.REMOVE_FRIEND -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_remove_friend_title)
            ViewerAgentVerb.MUTE -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_block_title)
            ViewerAgentVerb.UNMUTE -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_unblock_title)
            else -> stringResource(ViewerResourceBridge.stringResByName("uri_label_resident_profile", "Resident profile"))
        }
    val subtitle =
        prompt.sourceLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { source ->
            stringResource(FeatureWorldToolsR.string.uri_sheet_from_source, source)
        } ?: stringResource(FeatureWorldToolsR.string.uri_sheet_from_link)

    val contextLine =
        when {
            prompt.verb == ViewerAgentVerb.OFFER_TELEPORT && !currentLocationLabel.isNullOrBlank() ->
                stringResource(FeatureWorldToolsR.string.uri_agent_confirm_current_location, currentLocationLabel)

            else ->
                stringResource(ViewerResourceBridge.stringResByName("uri_label_resident_profile", "Resident profile"))
        }

    val bodyText =
        when (prompt.verb) {
            ViewerAgentVerb.PAY -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_pay_body, targetName)
            ViewerAgentVerb.OFFER_TELEPORT -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_offer_tp_body, targetName)
            ViewerAgentVerb.REQUEST_FRIEND -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_add_friend_body, targetName)
            ViewerAgentVerb.REMOVE_FRIEND -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_remove_friend_body, targetName)
            ViewerAgentVerb.MUTE -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_block_body, targetName)
            ViewerAgentVerb.UNMUTE -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_unblock_body, targetName)
            else -> targetName
        }

    val confirmLabel =
        when (prompt.verb) {
            ViewerAgentVerb.PAY -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_pay_cta)
            ViewerAgentVerb.OFFER_TELEPORT -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_offer_tp_cta)
            ViewerAgentVerb.REQUEST_FRIEND -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_add_friend_cta)
            ViewerAgentVerb.REMOVE_FRIEND -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_remove_friend_cta)
            ViewerAgentVerb.MUTE -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_block_cta)
            ViewerAgentVerb.UNMUTE -> stringResource(FeatureWorldToolsR.string.uri_agent_confirm_unblock_cta)
            else -> stringResource(ViewerResourceBridge.stringResByName("uri_dialog_close", "Close"))
        }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = subtitle,
        accentColor = if (isDestructive) cs.error else cs.primary,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("uri_agent_action_confirm_sheet"),
        footer = {
            val contentCs = MaterialTheme.colorScheme
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = look.densityTokens.listSpacing,
                verticalSpacing = look.densityTokens.listSpacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(ViewerResourceBridge.stringResByName("shell_login_cancel", "Cancel")),
                        onClick = onDismiss,
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "uri_agent_confirm_cancel",
                    ),
                    AdaptiveCardButtonAction(
                        label = confirmLabel,
                        onClick = onConfirm,
                        variant = ThemedButtonVariant.PRIMARY,
                        destructive = isDestructive,
                        colors = if (isDestructive) {
                            ButtonDefaults.buttonColors(
                                containerColor = contentCs.error,
                                contentColor = contentCs.onError,
                            )
                        } else {
                            null
                        },
                        testTag = "uri_agent_confirm_action",
                    ),
                ),
            )
        },
    ) {
        val frostedCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing + 8.dp),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = frostedCs.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing + 4.dp),
                ) {
                    ThemedInitialsBadge(
                        text = avatarMonogram(targetName),
                        baseSize = 48.dp,
                        containerColor = if (isDestructive) {
                            frostedCs.errorContainer
                        } else {
                            frostedCs.primaryContainer
                        },
                        contentColor = if (isDestructive) frostedCs.onErrorContainer else frostedCs.onPrimaryContainer,
                        shape = look.badgeShape,
                        textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = targetName,
                            style = MaterialTheme.typography.titleMedium,
                            color = frostedCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("uri_agent_confirm_target_name"),
                        )
                        Text(
                            text = contextLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("uri_agent_confirm_context"),
                        )
                    }
                }
            }

            Text(
                text = bodyText,
                style = MaterialTheme.typography.bodyMedium,
                color = frostedCs.onSurfaceVariant,
                modifier = Modifier.testTag("uri_agent_confirm_body"),
            )
        }
    }
}

@Composable
fun UriObjectImInfoSheetHost(host: ViewerHost) {
    val info by host.pendingObjectImInfo.collectAsStateWithLifecycle()
    val current = info ?: return
    val avatarNames by host.session.avatarNames.collectAsStateWithLifecycle()
    val displayNameFormat by host.session.displayNameFormat.collectAsStateWithLifecycle()
    val ownerName =
        current.ownerId?.let { ownerId ->
            if (current.groupOwned) {
                host.session.knownGroupName(ownerId)
            } else {
                avatarNames[ownerId]?.format(displayNameFormat)?.takeIf { it.isNotBlank() }
                    ?: host.session.knownName(ownerId)
            }
        }

    UriObjectImInfoSheet(
        info = current,
        ownerName = ownerName,
        onDismiss = host::dismissPendingObjectImInfo,
        onOpenOwner = { ownerId, groupOwned ->
            host.dismissPendingObjectImInfo()
            if (groupOwned) {
                host.openGroupInspector(ownerId)
            } else {
                host.openProfile(ownerId, ownerName.orEmpty())
            }
        },
        onTeleportToSlurl = { destination ->
            host.dismissPendingObjectImInfo()
            host.pendingTeleportPrompt.value = destination
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UriObjectImInfoSheet(
    info: PendingObjectImInfo,
    ownerName: String?,
    onDismiss: () -> Unit,
    onOpenOwner: (ownerId: UUID, groupOwned: Boolean) -> Unit,
    onTeleportToSlurl: (SlurlDestination) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val title = info.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("uri_label_object_info", "Object info")) }
    val subtitle =
        info.sourceLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { source ->
            stringResource(FeatureWorldToolsR.string.uri_sheet_from_source, source)
        } ?: stringResource(FeatureWorldToolsR.string.uri_sheet_from_link)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = subtitle,
        accentColor = cs.primary,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("uri_object_im_info_sheet"),
        footer = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("uri_object_im_close"),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("uri_dialog_close", "Close")),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (info.groupOwned) {
                ThemedChip(
                    selected = true,
                    onClick = {},
                    enabled = false,
                    label = {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.uri_object_im_group_owned),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.testTag("uri_object_im_group_badge"),
                )
            }

            if (info.ownerId != null) {
                val resolvedOwnerLabel =
                    ownerName?.takeIf { it.isNotBlank() }
                        ?: stringResource(
                            if (info.groupOwned) {
                                ViewerResourceBridge.stringResByName("uri_label_group_suffix", "Group")
                            } else {
                                ViewerResourceBridge.stringResByName("uri_agent_confirm_resident_fallback", "Resident")
                            },
                        )
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = look.cardShape,
                    containerColor = contentCs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                            ),
                            vertical = LocalLinkpointDensity.current.cardPadding,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.uri_object_im_owner_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                            )
                            Text(
                                text = resolvedOwnerLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("uri_object_im_owner_name"),
                            )
                        }
                        ThemedButton(
                            onClick = { info.ownerId?.let { onOpenOwner(it, info.groupOwned) } },
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("uri_object_im_open_owner"),
                        ) {
                            Text(
                                text = stringResource(
                                    if (info.groupOwned) ViewerResourceBridge.stringResByName("uri_label_group_info", "Group info") else FeatureWorldToolsR.string.uri_object_im_view_owner,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            val locationText = info.slurl?.toDisplayLabel() ?: info.rawSlurl
            if (!locationText.isNullOrBlank()) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = look.cardShape,
                    containerColor = contentCs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                            ),
                            vertical = LocalLinkpointDensity.current.cardPadding,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.uri_object_im_location_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                            )
                            Text(
                                text = locationText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("uri_object_im_slurl"),
                            )
                        }
                        info.slurl?.let { destination ->
                            ThemedButton(
                                onClick = { onTeleportToSlurl(destination) },
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("uri_object_im_teleport"),
                            ) {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("uri_object_im_teleport_cta", "Teleport")),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UriExperienceInspectorSheetHost(host: ViewerHost) {
    val state by host.experienceInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return

    when (current) {
        is UriExperienceInspectorState.Loading -> {
            UriInspectorLoadingSheet(
                title = stringResource(ViewerResourceBridge.stringResByName("uri_label_experience_profile", "Experience profile")),
                loadingMessage = stringResource(FeatureWorldToolsR.string.uri_experience_inspector_loading),
                onDismiss = host::dismissExperienceInspector,
                sheetTestTag = "uri_experience_inspector_sheet",
            )
        }

        is UriExperienceInspectorState.Error -> {
            UriInspectorErrorSheet(
                title = stringResource(ViewerResourceBridge.stringResByName("uri_label_experience_profile", "Experience profile")),
                message = current.message,
                fallbackMessage = stringResource(ViewerResourceBridge.stringResByName("uri_experience_inspector_unavailable", "Experience details are unavailable.")),
                onRetry = { host.openExperienceInspector(current.experienceId) },
                onDismiss = host::dismissExperienceInspector,
                sheetTestTag = "uri_experience_inspector_sheet",
                retryTestTag = "uri_experience_inspector_retry",
                closeTestTag = "uri_experience_inspector_close",
            )
        }

        is UriExperienceInspectorState.Loaded -> {
            val summary = current.summary
            val destination = summary.slurl.takeIf { it.isNotBlank() }?.let { SlurlParser.parse(it) }
            ThemedBottomSheet(
                onDismissRequest = host::dismissExperienceInspector,
                title = summary.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("uri_label_experience_profile", "Experience profile")) },
                subtitle = summary.ownerName.ifBlank { summary.maturityLabel },
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_experience_inspector_sheet"),
                footer = {
                    val closeLabel = stringResource(ViewerResourceBridge.stringResByName("uri_dialog_close", "Close"))
                    val teleportLabel = stringResource(ViewerResourceBridge.stringResByName("uri_object_im_teleport_cta", "Teleport"))
                    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                    AdaptiveCardActionBar(
                        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                        horizontalSpacing = spacing,
                        verticalSpacing = spacing,
                        actions = buildList {
                            add(
                                AdaptiveCardButtonAction(
                                    label = closeLabel,
                                    onClick = host::dismissExperienceInspector,
                                    variant = ThemedButtonVariant.OUTLINED,
                                ),
                            )
                            if (destination != null) {
                                add(
                                    AdaptiveCardButtonAction(
                                        label = teleportLabel,
                                        onClick = {
                                            host.dismissExperienceInspector()
                                            host.pendingTeleportPrompt.value = destination
                                        },
                                        variant = ThemedButtonVariant.PRIMARY,
                                    ),
                                )
                            }
                        },
                    )
                },
            ) {
                val contentCs = MaterialTheme.colorScheme
                if (summary.description.isNotBlank()) {
                    Text(
                        text = summary.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UriClassifiedInspectorSheetHost(host: ViewerHost) {
    val state by host.classifiedInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return

    when (current) {
        is UriClassifiedInspectorState.Loading -> {
            UriInspectorLoadingSheet(
                title = stringResource(ViewerResourceBridge.stringResByName("uri_label_classified_info", "Classified")),
                loadingMessage = stringResource(FeatureWorldToolsR.string.uri_classified_inspector_loading),
                onDismiss = host::dismissClassifiedInspector,
                sheetTestTag = "uri_classified_inspector_sheet",
            )
        }

        is UriClassifiedInspectorState.Error -> {
            UriInspectorErrorSheet(
                title = stringResource(ViewerResourceBridge.stringResByName("uri_label_classified_info", "Classified")),
                message = current.message,
                fallbackMessage = stringResource(ViewerResourceBridge.stringResByName("uri_classified_inspector_unavailable", "Classified details are unavailable.")),
                onRetry = { host.openClassifiedInspector(current.classifiedId) },
                onDismiss = host::dismissClassifiedInspector,
                sheetTestTag = "uri_classified_inspector_sheet",
                retryTestTag = "uri_classified_inspector_retry",
                closeTestTag = "uri_classified_inspector_close",
            )
        }

        is UriClassifiedInspectorState.Loaded -> {
            val detail = current.detail
            val destination =
                detail.simName.takeIf { it.isNotBlank() }?.let { sim ->
                    val localX = ((((detail.posGlobalX % 256.0) + 256.0) % 256.0).toInt()).coerceIn(0, 255)
                    val localY = ((((detail.posGlobalY % 256.0) + 256.0) % 256.0).toInt()).coerceIn(0, 255)
                    val localZ = detail.posGlobalZ.toInt().coerceIn(0, 4095)
                    SlurlDestination(region = sim, x = localX, y = localY, z = localZ)
                }
            ThemedBottomSheet(
                onDismissRequest = host::dismissClassifiedInspector,
                title = detail.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("uri_label_classified_info", "Classified")) },
                subtitle = detail.parcelName.ifBlank { detail.simName },
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_classified_inspector_sheet"),
                footer = {
                    val closeLabel = stringResource(ViewerResourceBridge.stringResByName("uri_dialog_close", "Close"))
                    val teleportLabel = stringResource(ViewerResourceBridge.stringResByName("uri_object_im_teleport_cta", "Teleport"))
                    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                    AdaptiveCardActionBar(
                        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                        horizontalSpacing = spacing,
                        verticalSpacing = spacing,
                        actions = buildList {
                            add(
                                AdaptiveCardButtonAction(
                                    label = closeLabel,
                                    onClick = host::dismissClassifiedInspector,
                                    variant = ThemedButtonVariant.OUTLINED,
                                ),
                            )
                            if (destination != null) {
                                add(
                                    AdaptiveCardButtonAction(
                                        label = teleportLabel,
                                        onClick = {
                                            host.dismissClassifiedInspector()
                                            host.pendingTeleportPrompt.value = destination
                                        },
                                        variant = ThemedButtonVariant.PRIMARY,
                                    ),
                                )
                            }
                        },
                    )
                },
            ) {
                val contentCs = MaterialTheme.colorScheme
                if (detail.description.isNotBlank()) {
                    Text(
                        text = detail.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UriEventInspectorSheetHost(host: ViewerHost) {
    val state by host.eventInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return

    when (current) {
        is UriEventInspectorState.Loading -> {
            UriInspectorLoadingSheet(
                title = stringResource(ViewerResourceBridge.stringResByName("uri_label_event_info", "Event")),
                loadingMessage = stringResource(FeatureWorldToolsR.string.uri_event_inspector_loading),
                onDismiss = host::dismissEventInspector,
                sheetTestTag = "uri_event_inspector_sheet",
            )
        }

        is UriEventInspectorState.Error -> {
            UriInspectorErrorSheet(
                title = stringResource(ViewerResourceBridge.stringResByName("uri_label_event_info", "Event")),
                message = current.message,
                fallbackMessage = stringResource(ViewerResourceBridge.stringResByName("uri_event_inspector_unavailable", "Event details are unavailable.")),
                onRetry = { host.openEventInspector(current.eventId) },
                onDismiss = host::dismissEventInspector,
                sheetTestTag = "uri_event_inspector_sheet",
                retryTestTag = "uri_event_inspector_retry",
                closeTestTag = "uri_event_inspector_close",
            )
        }

        is UriEventInspectorState.Loaded -> {
            val info = current.info
            val destination =
                info.simName.takeIf { it.isNotBlank() }?.let { sim ->
                    SlurlDestination(
                        region = sim,
                        x = info.localX.toInt().coerceIn(0, 255),
                        y = info.localY.toInt().coerceIn(0, 255),
                        z = info.globalZ.toInt().coerceIn(0, 4095),
                    )
                }
            ThemedBottomSheet(
                onDismissRequest = host::dismissEventInspector,
                title = info.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("uri_label_event_info", "Event")) },
                subtitle = listOf(info.date, info.simName).filter { it.isNotBlank() }.joinToString(" · "),
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_event_inspector_sheet"),
                footer = {
                    val closeLabel = stringResource(ViewerResourceBridge.stringResByName("uri_dialog_close", "Close"))
                    val teleportLabel = stringResource(ViewerResourceBridge.stringResByName("uri_object_im_teleport_cta", "Teleport"))
                    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                    AdaptiveCardActionBar(
                        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                        horizontalSpacing = spacing,
                        verticalSpacing = spacing,
                        actions = buildList {
                            add(
                                AdaptiveCardButtonAction(
                                    label = closeLabel,
                                    onClick = host::dismissEventInspector,
                                    variant = ThemedButtonVariant.OUTLINED,
                                ),
                            )
                            if (destination != null) {
                                add(
                                    AdaptiveCardButtonAction(
                                        label = teleportLabel,
                                        onClick = {
                                            host.dismissEventInspector()
                                            host.pendingTeleportPrompt.value = destination
                                        },
                                        variant = ThemedButtonVariant.PRIMARY,
                                    ),
                                )
                            }
                        },
                    )
                },
            ) {
                val contentCs = MaterialTheme.colorScheme
                if (info.description.isNotBlank()) {
                    Text(
                        text = info.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
    }
}

fun avatarMonogram(name: String): String {
    val parts = name.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> "${parts[0].first()}${parts[1].first()}".uppercase()
    }
}

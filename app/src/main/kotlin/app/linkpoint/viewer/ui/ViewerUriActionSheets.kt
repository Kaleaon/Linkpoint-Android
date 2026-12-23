package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.UriClassifiedInspectorState
import app.linkpoint.viewer.UriEventInspectorState
import app.linkpoint.viewer.UriExperienceInspectorState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import java.util.UUID

@Composable
internal fun UriAgentActionConfirmSheetHost(host: ViewerHost) {
    val pending by host.pendingAgentActionPrompt.collectAsStateWithLifecycle()
    val prompt = pending ?: return
    val avatarNames by host.session.avatarNames.collectAsStateWithLifecycle()
    val displayNameFormat by host.session.displayNameFormat.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val agentPos by host.session.agentPosition.collectAsStateWithLifecycle()
    val residentFallback = stringResource(R.string.uri_agent_confirm_resident_fallback)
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
internal fun UriAgentActionConfirmSheet(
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
            ViewerAgentVerb.PAY -> stringResource(R.string.uri_agent_confirm_pay_title)
            ViewerAgentVerb.OFFER_TELEPORT -> stringResource(R.string.uri_agent_confirm_offer_tp_title)
            ViewerAgentVerb.REQUEST_FRIEND -> stringResource(R.string.uri_agent_confirm_add_friend_title)
            ViewerAgentVerb.REMOVE_FRIEND -> stringResource(R.string.uri_agent_confirm_remove_friend_title)
            ViewerAgentVerb.MUTE -> stringResource(R.string.uri_agent_confirm_block_title)
            ViewerAgentVerb.UNMUTE -> stringResource(R.string.uri_agent_confirm_unblock_title)
            else -> stringResource(R.string.uri_label_resident_profile)
        }
    val subtitle =
        prompt.sourceLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { source ->
            stringResource(R.string.uri_sheet_from_source, source)
        } ?: stringResource(R.string.uri_sheet_from_link)

    val contextLine =
        when {
            prompt.verb == ViewerAgentVerb.OFFER_TELEPORT && !currentLocationLabel.isNullOrBlank() ->
                stringResource(R.string.uri_agent_confirm_current_location, currentLocationLabel)

            else ->
                prompt.agentId.toString().take(8)
        }

    val bodyText =
        when (prompt.verb) {
            ViewerAgentVerb.PAY -> stringResource(R.string.uri_agent_confirm_pay_body, targetName)
            ViewerAgentVerb.OFFER_TELEPORT -> stringResource(R.string.uri_agent_confirm_offer_tp_body, targetName)
            ViewerAgentVerb.REQUEST_FRIEND -> stringResource(R.string.uri_agent_confirm_add_friend_body, targetName)
            ViewerAgentVerb.REMOVE_FRIEND -> stringResource(R.string.uri_agent_confirm_remove_friend_body, targetName)
            ViewerAgentVerb.MUTE -> stringResource(R.string.uri_agent_confirm_block_body, targetName)
            ViewerAgentVerb.UNMUTE -> stringResource(R.string.uri_agent_confirm_unblock_body, targetName)
            else -> targetName
        }

    val confirmLabel =
        when (prompt.verb) {
            ViewerAgentVerb.PAY -> stringResource(R.string.uri_agent_confirm_pay_cta)
            ViewerAgentVerb.OFFER_TELEPORT -> stringResource(R.string.uri_agent_confirm_offer_tp_cta)
            ViewerAgentVerb.REQUEST_FRIEND -> stringResource(R.string.uri_agent_confirm_add_friend_cta)
            ViewerAgentVerb.REMOVE_FRIEND -> stringResource(R.string.uri_agent_confirm_remove_friend_cta)
            ViewerAgentVerb.MUTE -> stringResource(R.string.uri_agent_confirm_block_cta)
            ViewerAgentVerb.UNMUTE -> stringResource(R.string.uri_agent_confirm_unblock_cta)
            else -> stringResource(R.string.uri_dialog_close)
        }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = subtitle,
        accentColor = if (isDestructive) cs.error else cs.primary,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("uri_agent_action_confirm_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing + 8.dp),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing + 4.dp),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        shape = look.badgeShape,
                        containerColor = if (isDestructive) {
                            cs.errorContainer
                        } else {
                            cs.primaryContainer
                        },
                        useDefaultBorder = false,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = avatarMonogram(targetName),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDestructive) cs.onErrorContainer else cs.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight title/subtitle stack micro-gap
                    ) {
                        Text(
                            text = targetName,
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("uri_agent_confirm_target_name"),
                        )
                        Text(
                            text = contextLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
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
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("uri_agent_confirm_body"),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("uri_agent_confirm_cancel"),
                ) {
                    Text(
                        text = stringResource(R.string.shell_login_cancel),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onConfirm,
                    variant = ThemedButtonVariant.PRIMARY,
                    colors = if (isDestructive) {
                        ButtonDefaults.buttonColors(
                            containerColor = cs.error,
                            contentColor = cs.onError,
                        )
                    } else {
                        null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("uri_agent_confirm_action"),
                ) {
                    Text(
                        text = confirmLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun UriObjectImInfoSheetHost(host: ViewerHost) {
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
internal fun UriObjectImInfoSheet(
    info: PendingObjectImInfo,
    ownerName: String?,
    onDismiss: () -> Unit,
    onOpenOwner: (ownerId: UUID, groupOwned: Boolean) -> Unit,
    onTeleportToSlurl: (SlurlDestination) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val title = info.name.ifBlank { stringResource(R.string.uri_label_object_info) }
    val subtitle =
        info.sourceLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { source ->
            stringResource(R.string.uri_sheet_from_source, source)
        } ?: stringResource(R.string.uri_sheet_from_link)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = subtitle,
        accentColor = cs.primary,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("uri_object_im_info_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
        ) {
            if (info.groupOwned) {
                ThemedChip(
                    selected = true,
                    onClick = {},
                    enabled = false,
                    label = {
                        Text(
                            text = stringResource(R.string.uri_object_im_group_owned),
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
                        ?: info.ownerId.toString().take(8)
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = look.cardShape,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight title/subtitle stack micro-gap
                        ) {
                            Text(
                                text = stringResource(R.string.uri_object_im_owner_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = resolvedOwnerLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("uri_object_im_owner_name"),
                            )
                        }
                        ThemedButton(
                            onClick = { onOpenOwner(info.ownerId, info.groupOwned) },
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("uri_object_im_open_owner"),
                        ) {
                            Text(
                                text = stringResource(
                                    if (info.groupOwned) R.string.uri_label_group_info else R.string.uri_object_im_view_owner,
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
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight title/subtitle stack micro-gap
                        ) {
                            Text(
                                text = stringResource(R.string.uri_object_im_location_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = locationText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurface,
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
                                    text = stringResource(R.string.uri_object_im_teleport_cta),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("uri_object_im_close"),
            ) {
                Text(
                    text = stringResource(R.string.uri_dialog_close),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UriExperienceInspectorSheetHost(host: ViewerHost) {
    val state by host.experienceInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return
    val cs = MaterialTheme.colorScheme

    when (current) {
        is UriExperienceInspectorState.Loading -> {
            ThemedBottomSheet(
                onDismissRequest = host::dismissExperienceInspector,
                title = stringResource(R.string.uri_label_experience_profile),
                subtitle = current.experienceId.toString(),
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_experience_inspector_sheet"),
            ) {
                val loadingText = stringResource(R.string.uri_experience_inspector_loading)
                Text(loadingText, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                SkeletonDetail(contentDescription = loadingText, modifier = Modifier.fillMaxWidth())
            }
        }

        is UriExperienceInspectorState.Error -> {
            ThemedBottomSheet(
                onDismissRequest = host::dismissExperienceInspector,
                title = stringResource(R.string.uri_label_experience_profile),
                subtitle = current.experienceId.toString(),
                accentColor = cs.error,
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_experience_inspector_sheet"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing)) {
                    Text(
                        text = current.message.ifBlank { stringResource(R.string.uri_experience_inspector_unavailable) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.error,
                    )
                    ThemedButton(
                        onClick = host::dismissExperienceInspector,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.uri_dialog_close), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        is UriExperienceInspectorState.Loaded -> {
            val summary = current.summary
            val destination = summary.slurl.takeIf { it.isNotBlank() }?.let { SlurlParser.parse(it) }
            ThemedBottomSheet(
                onDismissRequest = host::dismissExperienceInspector,
                title = summary.name.ifBlank { stringResource(R.string.uri_label_experience_profile) },
                subtitle = summary.ownerName.ifBlank { summary.maturityLabel },
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_experience_inspector_sheet"),
            ) {
                val sectionSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing
                Column(verticalArrangement = Arrangement.spacedBy(sectionSpacing)) {
                    if (summary.description.isNotBlank()) {
                        Text(
                            text = summary.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
                    ) {
                        ThemedButton(
                            onClick = host::dismissExperienceInspector,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(stringResource(R.string.uri_dialog_close), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (destination != null) {
                            ThemedButton(
                                onClick = {
                                    host.dismissExperienceInspector()
                                    host.pendingTeleportPrompt.value = destination
                                },
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.uri_object_im_teleport_cta), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
internal fun UriClassifiedInspectorSheetHost(host: ViewerHost) {
    val state by host.classifiedInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return
    val cs = MaterialTheme.colorScheme

    when (current) {
        is UriClassifiedInspectorState.Loading -> {
            ThemedBottomSheet(
                onDismissRequest = host::dismissClassifiedInspector,
                title = stringResource(R.string.uri_label_classified_info),
                subtitle = current.classifiedId.toString(),
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_classified_inspector_sheet"),
            ) {
                val loadingText = stringResource(R.string.uri_classified_inspector_loading)
                Text(loadingText, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                SkeletonDetail(contentDescription = loadingText, modifier = Modifier.fillMaxWidth())
            }
        }

        is UriClassifiedInspectorState.Error -> {
            ThemedBottomSheet(
                onDismissRequest = host::dismissClassifiedInspector,
                title = stringResource(R.string.uri_label_classified_info),
                subtitle = current.classifiedId.toString(),
                accentColor = cs.error,
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_classified_inspector_sheet"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing)) {
                    Text(
                        text = current.message.ifBlank { stringResource(R.string.uri_classified_inspector_unavailable) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.error,
                    )
                    ThemedButton(
                        onClick = host::dismissClassifiedInspector,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.uri_dialog_close), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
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
                title = detail.name.ifBlank { stringResource(R.string.uri_label_classified_info) },
                subtitle = detail.parcelName.ifBlank { detail.simName },
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_classified_inspector_sheet"),
            ) {
                val sectionSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing
                Column(verticalArrangement = Arrangement.spacedBy(sectionSpacing)) {
                    if (detail.description.isNotBlank()) {
                        Text(
                            text = detail.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
                    ) {
                        ThemedButton(
                            onClick = host::dismissClassifiedInspector,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(stringResource(R.string.uri_dialog_close), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (destination != null) {
                            ThemedButton(
                                onClick = {
                                    host.dismissClassifiedInspector()
                                    host.pendingTeleportPrompt.value = destination
                                },
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.uri_object_im_teleport_cta), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
internal fun UriEventInspectorSheetHost(host: ViewerHost) {
    val state by host.eventInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return
    val cs = MaterialTheme.colorScheme

    when (current) {
        is UriEventInspectorState.Loading -> {
            ThemedBottomSheet(
                onDismissRequest = host::dismissEventInspector,
                title = stringResource(R.string.uri_label_event_info),
                subtitle = "#${current.eventId}",
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_event_inspector_sheet"),
            ) {
                val loadingText = stringResource(R.string.uri_event_inspector_loading)
                Text(loadingText, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                SkeletonDetail(contentDescription = loadingText, modifier = Modifier.fillMaxWidth())
            }
        }

        is UriEventInspectorState.Error -> {
            ThemedBottomSheet(
                onDismissRequest = host::dismissEventInspector,
                title = stringResource(R.string.uri_label_event_info),
                subtitle = "#${current.eventId}",
                accentColor = cs.error,
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_event_inspector_sheet"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing)) {
                    Text(
                        text = current.message.ifBlank { stringResource(R.string.uri_event_inspector_unavailable) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.error,
                    )
                    ThemedButton(
                        onClick = host::dismissEventInspector,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.uri_dialog_close), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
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
                title = info.name.ifBlank { stringResource(R.string.uri_label_event_info) },
                subtitle = listOf(info.date, info.simName).filter { it.isNotBlank() }.joinToString(" · "),
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                modifier = Modifier.testTag("uri_event_inspector_sheet"),
            ) {
                val sectionSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing
                Column(verticalArrangement = Arrangement.spacedBy(sectionSpacing)) {
                    if (info.description.isNotBlank()) {
                        Text(
                            text = info.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
                    ) {
                        ThemedButton(
                            onClick = host::dismissEventInspector,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(stringResource(R.string.uri_dialog_close), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (destination != null) {
                            ThemedButton(
                                onClick = {
                                    host.dismissEventInspector()
                                    host.pendingTeleportPrompt.value = destination
                                },
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.uri_object_im_teleport_cta), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun avatarMonogram(name: String): String {
    val parts = name.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> "${parts[0].first()}${parts[1].first()}".uppercase()
    }
}

package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateDefaults
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.UUID

@Composable
internal fun ParcelEditDetailsCard(
    host: ViewerHost,
    activeDraft: ParcelEditDraft,
    showEditDetails: Boolean,
    saving: Boolean,
    isSavingGeneral: Boolean,
    onToggleExpand: () -> Unit,
    onDraftChange: (ParcelEditDraft) -> Unit,
    onSaveGeneral: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_edit_details_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ThemedButton(
                onClick = onToggleExpand,
                variant = ThemedButtonVariant.TEXT,
                stateDescription = stringResource(
                    if (showEditDetails) {
                        R.string.a11y_state_expanded
                    } else {
                        R.string.a11y_state_collapsed
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_edit_details_toggle"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.parcel_edit_details_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        imageVector = if (showEditDetails) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                    )
                }
            }
            if (showEditDetails) {
                ThemedTextField(
                    value = activeDraft.name,
                    onValueChange = { onDraftChange(activeDraft.withName(it)) },
                    label = { Text(stringResource(R.string.settings_parcel_admin_parcel_name)) },
                    singleLine = true,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("parcel_name_input"),
                )
                ThemedTextField(
                    value = activeDraft.description,
                    onValueChange = { onDraftChange(activeDraft.withDescription(it)) },
                    label = { Text(stringResource(R.string.settings_parcel_admin_description)) },
                    minLines = 2,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("parcel_description_input"),
                )
                ThemedButton(
                    onClick = onSaveGeneral,
                    enabled = !saving,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(
                            minHeight = 48.dp,
                        ).testTag("parcel_save_general"),
                ) {
                    if (isSavingGeneral) {
                        CrystalLoader(
                            modifier = Modifier.size(16.dp).testTag("parcel_save_general_progress"),
                            variant = CrystalLoaderVariant.Inline,
                            bounded = true,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.settings_parcel_admin_save_parcel_changes))
                }
            }
        }
    }
}

@Composable
internal fun ParcelSharedMediaCard(
    host: ViewerHost,
    parcel: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    isMediaObscuredForVisitor: Boolean,
    canReloadMedia: Boolean,
    externalMediaUrl: String?,
    onMediaUrlChange: (String) -> Unit,
    onReloadMedia: () -> Unit,
    onOpenSharedMedia: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = look.cardSurface,
        border = look.cardBorder,
        borderColor = cs.outlineVariant,
        modifier =
        modifier
            .fillMaxWidth()
            .testTag("parcel_shared_media_card"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.parcel_shared_media_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                val mediaType = parcel.media?.type?.takeIf { it.isNotBlank() && it != "none/none" }
                if (mediaType != null) {
                    Text(
                        text = mediaType,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedTextField(
                value = if (isMediaObscuredForVisitor) {
                    stringResource(R.string.parcel_media_url_hidden)
                } else {
                    activeDraft.mediaUrl
                },
                onValueChange = { if (canManage) onMediaUrlChange(it) },
                readOnly = !canManage,
                label = { Text(stringResource(R.string.settings_parcel_admin_parcel_media_url)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("parcel_media_url_input"),
            )
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
            ) {
                ThemedButton(
                    onClick = onReloadMedia,
                    enabled = canReloadMedia,
                    variant = ThemedButtonVariant.TONAL,
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                        )
                        .testTag("parcel_reload_shared_media"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.parcel_action_reload_media))
                }
                ThemedButton(
                    onClick = onOpenSharedMedia,
                    enabled = externalMediaUrl != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                        )
                        .testTag("parcel_open_shared_media"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_parcel_admin_open_shared_media))
                }
            }
        }
    }
}

@Composable
internal fun ParcelAudioPrivacyCard(
    draft: ParcelEditDraft,
    canManage: Boolean,
    hasParcelPropertiesUpdateCap: Boolean,
    onDraftChange: (ParcelEditDraft) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val soundLocalEnabled = (draft.flags and ParcelFlags.SOUND_LOCAL) != 0L
    val parcelVoiceEnabled = (draft.flags and ParcelFlags.ALLOW_VOICE_CHAT) != 0L
    val voiceRestrictedToParcel =
        parcelVoiceEnabled && (draft.flags and ParcelFlags.USE_ESTATE_VOICE_CHAN) == 0L
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag("parcel_audio_privacy_card"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemedSectionTitle(stringResource(R.string.settings_parcel_admin_audio_privacy_title))
            if (!hasParcelPropertiesUpdateCap) {
                Text(
                    text = stringResource(R.string.settings_parcel_admin_obscure_cap_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_obscure_cap_unsupported_note"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(R.string.settings_parcel_admin_obscure_music_title),
                summary = stringResource(R.string.settings_parcel_admin_obscure_music_summary),
                checked = draft.obscureMusic,
                onCheckedChange = { on ->
                    if (canManage && hasParcelPropertiesUpdateCap) {
                        onDraftChange(draft.withObscureMusic(on))
                    }
                },
                enabled = canManage && hasParcelPropertiesUpdateCap,
                modifier = Modifier.testTag("parcel_obscure_music_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.settings_parcel_admin_obscure_media_title),
                summary = stringResource(R.string.settings_parcel_admin_obscure_media_summary),
                checked = draft.obscureMedia,
                onCheckedChange = { on ->
                    if (canManage && hasParcelPropertiesUpdateCap) {
                        onDraftChange(draft.withObscureMedia(on))
                    }
                },
                enabled = canManage && hasParcelPropertiesUpdateCap,
                modifier = Modifier.testTag("parcel_obscure_media_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.settings_parcel_admin_sound_local_title),
                summary = stringResource(R.string.settings_parcel_admin_sound_local_summary),
                checked = soundLocalEnabled,
                onCheckedChange = { on ->
                    if (canManage) {
                        val nextFlags =
                            if (on) {
                                draft.flags or ParcelFlags.SOUND_LOCAL
                            } else {
                                draft.flags and ParcelFlags.SOUND_LOCAL.inv()
                            }
                        onDraftChange(draft.withFlags(nextFlags))
                    }
                },
                enabled = canManage,
                modifier = Modifier.testTag("parcel_sound_local_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.settings_parcel_admin_voice_restrict_title),
                summary = stringResource(R.string.settings_parcel_admin_voice_restrict_summary),
                checked = voiceRestrictedToParcel,
                onCheckedChange = { on ->
                    if (canManage && parcelVoiceEnabled) {
                        val nextFlags =
                            if (on) {
                                draft.flags and ParcelFlags.USE_ESTATE_VOICE_CHAN.inv()
                            } else {
                                draft.flags or ParcelFlags.USE_ESTATE_VOICE_CHAN
                            }
                        onDraftChange(draft.withFlags(nextFlags))
                    }
                },
                enabled = canManage && parcelVoiceEnabled,
                modifier = Modifier.testTag("parcel_voice_restrict_switch"),
            )
        }
    }
}

@Composable
internal fun ParcelOwnershipAccessCard(
    parcel: ParcelInfo,
    knownNames: Map<UUID, String>,
    groups: List<GroupInfo>,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val validGroupId = parcel.groupId?.takeIf { it != Messages.NULL_UUID }
    val groupName = validGroupId?.let { gid ->
        groups.firstOrNull { it.id == gid }?.name?.takeIf { it.isNotBlank() }
    }
    val ownerValue =
        if (parcel.isGroupOwned) {
            groupName
                ?: parcel.ownerId?.takeIf { it != Messages.NULL_UUID }?.let { oid ->
                    groups.firstOrNull { it.id == oid }?.name?.takeIf { it.isNotBlank() }
                }
                ?: stringResource(R.string.parcel_ownership_group_owned)
        } else {
            parcel.ownerId?.takeIf { it != Messages.NULL_UUID }?.let { oid ->
                resolveResidentDisplayName(knownNames[oid], "Loading resident...")
            } ?: "—"
        }
    val groupDeedValue =
        when {
            parcel.isGroupOwned && groupName != null ->
                stringResource(R.string.parcel_ownership_group_deeded_named, groupName)

            parcel.isGroupOwned ->
                stringResource(R.string.parcel_ownership_group_deeded)

            groupName != null -> groupName

            validGroupId != null -> stringResource(R.string.parcel_ownership_group_set)

            else -> stringResource(R.string.parcel_ownership_group_none)
        }
    val isForSale = (parcel.parcelFlags and ParcelFlags.FOR_SALE) != 0L
    val saleValue =
        if (isForSale) {
            stringResource(R.string.parcel_ownership_sale_for_sale_price, parcel.salePrice)
        } else {
            stringResource(R.string.parcel_ownership_sale_not_for_sale)
        }
    val hasSnapshot = parcel.snapshotId != null && parcel.snapshotId != Messages.NULL_UUID
    val isPublicDirectory = (parcel.parcelFlags and ParcelFlags.SHOW_DIRECTORY) != 0L
    val snapshotValue =
        when {
            isPublicDirectory && hasSnapshot -> stringResource(R.string.parcel_ownership_snapshot_public_set)
            isPublicDirectory -> stringResource(R.string.parcel_ownership_snapshot_public_none)
            hasSnapshot -> stringResource(R.string.parcel_ownership_snapshot_private_set)
            else -> stringResource(R.string.parcel_ownership_snapshot_private_none)
        }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_ownership_access_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.parcel_ownership_access_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ParcelSummaryFieldTile(
                    label = stringResource(R.string.parcel_ownership_owner_label),
                    value = ownerValue,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("parcel_ownership_owner"),
                )
                ParcelSummaryFieldTile(
                    label = stringResource(R.string.parcel_ownership_group_label),
                    value = groupDeedValue,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("parcel_ownership_group"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ParcelSummaryFieldTile(
                    label = stringResource(R.string.parcel_ownership_sale_label),
                    value = saleValue,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("parcel_ownership_sale"),
                )
                ParcelSummaryFieldTile(
                    label = stringResource(R.string.parcel_ownership_snapshot_label),
                    value = snapshotValue,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("parcel_ownership_snapshot"),
                )
            }
        }
    }
}

@Composable
private fun ParcelSummaryFieldTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = MaterialTheme.shapes.small,
        containerColor = cs.surfaceContainer,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class ParcelFlagSummaryItem(
    val tag: String,
    @param:StringRes val labelRes: Int,
    val enabled: Boolean,
)

@Composable
internal fun ParcelFlagsSummaryCard(
    parcelFlags: Long,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val items = listOf(
        ParcelFlagSummaryItem(
            tag = "parcel_flag_voice_chat",
            labelRes = R.string.parcel_flag_voice_chat,
            enabled = (parcelFlags and ParcelFlags.ALLOW_VOICE_CHAT) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_run_scripts",
            labelRes = R.string.parcel_flag_run_scripts,
            enabled = (parcelFlags and (ParcelFlags.ALLOW_OTHER_SCRIPTS or ParcelFlags.ALLOW_GROUP_SCRIPTS)) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_fly_enabled",
            labelRes = R.string.parcel_flag_fly_enabled,
            enabled = (parcelFlags and ParcelFlags.ALLOW_FLY) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_push_restricted",
            labelRes = R.string.parcel_flag_push_restricted,
            enabled = (parcelFlags and ParcelFlags.RESTRICT_PUSHOBJECT) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_safe_area",
            labelRes = R.string.parcel_flag_safe_area,
            enabled = (parcelFlags and ParcelFlags.ALLOW_DAMAGE) == 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_create_objects",
            labelRes = R.string.parcel_flag_create_objects,
            enabled = (parcelFlags and ParcelFlags.CREATE_OBJECTS) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_edit_terrain",
            labelRes = R.string.parcel_flag_edit_terrain,
            enabled = (parcelFlags and ParcelFlags.ALLOW_TERRAFORM) != 0L,
        ),
    )

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_flags_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.parcel_flags_card_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            for (pair in items.chunked(2)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (flag in pair) {
                        ParcelFlagStatusTile(
                            label = stringResource(flag.labelRes),
                            enabled = flag.enabled,
                            modifier = Modifier
                                .weight(1f)
                                .testTag(flag.tag),
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ParcelFlagStatusTile(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val stateLabel = stringResource(
        if (enabled) R.string.parcel_flag_state_enabled else R.string.parcel_flag_state_disabled,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = MaterialTheme.shapes.small,
        containerColor = cs.surfaceContainer,
        modifier = modifier.semantics(mergeDescendants = true) {
            stateDescription = stateLabel
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (enabled) Icons.Filled.Check else Icons.Filled.Close,
                contentDescription = null,
                tint = if (enabled) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) cs.onSurface else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

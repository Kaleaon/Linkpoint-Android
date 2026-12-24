package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus

@Composable
internal fun ParcelMediaConfigCard(
    host: ViewerHost,
    draft: ParcelEditDraft,
    canManage: Boolean,
    hasParcelPropertiesUpdateCap: Boolean,
    onDraftChange: (ParcelEditDraft) -> Unit,
    onChooseTexture: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val capEditable = canManage && hasParcelPropertiesUpdateCap
    var mimeMenuExpanded by remember { mutableStateOf(false) }
    val mimeOptions = remember(draft.mediaType) {
        val trimmed = draft.mediaType.trim()
        if (trimmed.isNotEmpty() && trimmed !in PARCEL_MEDIA_MIME_PRESETS) {
            PARCEL_MEDIA_MIME_PRESETS + trimmed
        } else {
            PARCEL_MEDIA_MIME_PRESETS
        }
    }
    val mimeAutoLabel = stringResource(R.string.settings_parcel_admin_media_mime_none)
    val selectedMimeLabel = draft.mediaType.trim().ifBlank { mimeAutoLabel }

    ThemedSurface(
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag("parcel_media_config_card"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.settings_parcel_admin_media_config_title))
            if (!hasParcelPropertiesUpdateCap) {
                Text(
                    text = stringResource(R.string.settings_parcel_admin_media_cap_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_media_cap_unsupported_note"),
                )
            }
            ParcelTextureSelectorRow(
                host = host,
                label = stringResource(R.string.settings_parcel_admin_media_replace_texture),
                textureId = draft.mediaTextureId,
                canManage = canManage,
                chooseTag = "parcel_media_texture_choose",
                clearTag = "parcel_media_texture_clear",
                valueTag = "parcel_media_texture_value",
                onChoose = onChooseTexture,
                onClear = {
                    if (canManage) {
                        onDraftChange(draft.withMediaTextureId(null))
                    }
                },
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                ThemedSurface(
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.surfaceContainerLowest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .audioClickable(
                            enabled = capEditable,
                            role = Role.DropdownList,
                            onClick = { mimeMenuExpanded = true },
                        )
                        .testTag("parcel_media_mime_dropdown"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_parcel_admin_media_mime_type),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = selectedMimeLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (capEditable) cs.onSurface else cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                ThemedDropdownMenu(
                    expanded = mimeMenuExpanded,
                    onDismissRequest = { mimeMenuExpanded = false },
                ) {
                    for (mime in mimeOptions) {
                        val optionLabel = mime.ifBlank { mimeAutoLabel }
                        val tagSuffix = mime.ifBlank { "none" }.replace("/", "_")
                        ThemedDropdownMenuItem(
                            text = { Text(optionLabel) },
                            onClick = {
                                mimeMenuExpanded = false
                                if (capEditable) {
                                    onDraftChange(draft.withMediaType(mime))
                                }
                            },
                            modifier = Modifier.testTag("parcel_media_mime_option_$tagSuffix"),
                        )
                    }
                }
            }
            ThemedTextField(
                value = draft.mediaDescription,
                onValueChange = { if (capEditable) onDraftChange(draft.withMediaDescription(it)) },
                enabled = capEditable,
                readOnly = !capEditable,
                label = { Text(stringResource(R.string.settings_parcel_admin_media_description)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("parcel_media_desc_input"),
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_parcel_admin_media_auto_scale),
                    checked = draft.mediaAutoScale,
                    onCheckedChange = { on ->
                        if (canManage) {
                            onDraftChange(draft.withMediaAutoScale(on))
                        }
                    },
                    enabled = canManage,
                    modifier = Modifier.testTag("parcel_media_auto_scale_switch"),
                )
                ThemedHorizontalDivider()
                ThemedSwitchRow(
                    title = stringResource(R.string.settings_parcel_admin_media_loop),
                    checked = draft.mediaLoop,
                    onCheckedChange = { on ->
                        if (capEditable) {
                            onDraftChange(draft.withMediaLoop(on))
                        }
                    },
                    enabled = capEditable,
                    modifier = Modifier.testTag("parcel_media_loop_switch"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                ThemedTextField(
                    value = draft.mediaWidthText,
                    onValueChange = { if (capEditable) onDraftChange(draft.withMediaWidthText(it)) },
                    enabled = capEditable,
                    readOnly = !capEditable,
                    label = { Text(stringResource(R.string.settings_parcel_admin_media_width)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("parcel_media_width_input"),
                )
                ThemedTextField(
                    value = draft.mediaHeightText,
                    onValueChange = { if (capEditable) onDraftChange(draft.withMediaHeightText(it)) },
                    enabled = capEditable,
                    readOnly = !capEditable,
                    label = { Text(stringResource(R.string.settings_parcel_admin_media_height)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("parcel_media_height_input"),
                )
            }
        }
    }
}

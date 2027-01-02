package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnFormRow
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedDropdownSelector
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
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

    ThemedAccordionBodyContainer(
        containerColor = cs.surfaceContainerLow,
        boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag("parcel_media_config_card"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.settings_parcel_admin_media_config_title))
            if (!hasParcelPropertiesUpdateCap) {
                Text(
                    text = stringResource(R.string.settings_parcel_admin_media_cap_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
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
            ThemedDropdownSelector(
                label = stringResource(R.string.settings_parcel_admin_media_mime_type),
                selectedValue = selectedMimeLabel,
                expanded = mimeMenuExpanded,
                onExpandedChange = { mimeMenuExpanded = it },
                enabled = capEditable,
                showLabel = true,
                modifier = Modifier.testTag("parcel_media_mime_dropdown"),
            ) {
                val activeMime = draft.mediaType.trim()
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
                        selected = mime == activeMime,
                        modifier = Modifier.testTag("parcel_media_mime_option_$tagSuffix"),
                    )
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
            AdaptiveTwoColumnFormRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing,
                first = { fieldModifier ->
                    ThemedTextField(
                        value = draft.mediaWidthText,
                        onValueChange = { if (capEditable) onDraftChange(draft.withMediaWidthText(it)) },
                        enabled = capEditable,
                        readOnly = !capEditable,
                        label = { Text(stringResource(R.string.settings_parcel_admin_media_width)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = fieldModifier
                            .worldTextInputFocus(host.worldInput)
                            .testTag("parcel_media_width_input"),
                    )
                },
                second = { fieldModifier ->
                    ThemedTextField(
                        value = draft.mediaHeightText,
                        onValueChange = { if (capEditable) onDraftChange(draft.withMediaHeightText(it)) },
                        enabled = capEditable,
                        readOnly = !capEditable,
                        label = { Text(stringResource(R.string.settings_parcel_admin_media_height)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = fieldModifier
                            .worldTextInputFocus(host.worldInput)
                            .testTag("parcel_media_height_input"),
                    )
                },
            )
        }
    }
}

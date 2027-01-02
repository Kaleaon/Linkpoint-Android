package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.MerchantReplyTemplate
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

const val MERCHANT_REPLY_TEMPLATE_MAX_INLINE_ACTIONS: Int = 1
const val MERCHANT_REPLY_TEMPLATE_ROW_ACTION_TRIGGER: String = "overflowMenu"
val MERCHANT_REPLY_TEMPLATE_OVERFLOW_ACTIONS: List<String> = listOf(
    "moveUp",
    "moveDown",
    "edit",
    "delete",
)
const val MERCHANT_REPLY_TEMPLATE_MIN_TOUCH_TARGET_DP: Int = 48

/**
 * Compact strip rendered above the IM composer when toggled open, exposing saved merchant reply
 * templates for one-tap draft insertion (never auto-sending) plus a manager action.
 */
@Composable
fun ImMerchantReplyTemplateStrip(
    templates: List<MerchantReplyTemplate>,
    onSelectTemplate: (MerchantReplyTemplate) -> Unit,
    onManageTemplates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        shape = look.tileShape,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = density.textButtonHorizontalPadding, vertical = look.densityTokens.compactSpacing)
            .testTag("im_merchant_reply_template_strip"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.sectionSpacing, vertical = look.densityTokens.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.im_merchant_templates_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = onManageTemplates,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("im_merchant_templates_manage_button"),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.im_merchant_templates_manage_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (templates.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.im_merchant_templates_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedButton(
                        onClick = onManageTemplates,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("im_merchant_templates_add_empty_button"),
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.im_merchant_templates_add_action),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                ThemedFlowActionRow(
                    horizontalSpacing = look.densityTokens.compactSpacing,
                    verticalSpacing = look.densityTokens.compactSpacing,
                ) {
                    templates.forEach { template ->
                        val chipCd = stringResource(FeatureSocialR.string.im_merchant_template_insert_cd, template.label)
                        ThemedChip(
                            label = template.label,
                            onClick = { onSelectTemplate(template) },
                            icon = LinkpointIcons.Comms.Reply,
                            contentDescription = chipCd,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("im_merchant_template_chip_${template.id}"),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Modal bottom sheet allowing merchants to create, edit, reorder, and delete per-account IM
 * support reply templates with placeholder helpers (`{buyer}`, `{item}`, `{amount}`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MerchantReplyTemplateManagerSheet(
    templates: List<MerchantReplyTemplate>,
    onSaveTemplate: (id: String?, label: String, body: String) -> Unit,
    onDeleteTemplate: (id: String) -> Unit,
    onMoveTemplate: (id: String, delta: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var editingId by remember { mutableStateOf<String?>(null) }
    var labelInput by remember { mutableStateOf("") }
    var bodyInput by remember { mutableStateOf("") }
    var pendingDeleteTemplate by remember { mutableStateOf<MerchantReplyTemplate?>(null) }

    fun resetForm() {
        editingId = null
        labelInput = ""
        bodyInput = ""
    }

    fun appendPlaceholder(token: String) {
        val sep = if (bodyInput.isBlank() || bodyInput.endsWith(" ") || bodyInput.endsWith("\n")) "" else " "
        bodyInput = bodyInput + sep + token
    }

    ThemedBottomSheet(
        title = stringResource(FeatureSocialR.string.im_merchant_templates_manager_title),
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "im_merchant_template_manager_close",
        closeContentDescription = stringResource(FeatureSocialR.string.im_merchant_templates_close_cd),
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("im_merchant_template_manager_sheet"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = density.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Text(
                text = if (editingId == null) {
                    stringResource(FeatureSocialR.string.im_merchant_templates_new_heading)
                } else {
                    stringResource(FeatureSocialR.string.im_merchant_templates_edit_heading)
                },
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            ThemedTextField(
                value = labelInput,
                onValueChange = { labelInput = it.take(MerchantReplyTemplate.MAX_LABEL_LENGTH) },
                label = { Text(stringResource(FeatureSocialR.string.im_merchant_template_label_hint)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("im_merchant_template_label_input"),
            )

            ThemedTextField(
                value = bodyInput,
                onValueChange = { bodyInput = it.take(MerchantReplyTemplate.MAX_BODY_LENGTH) },
                label = { Text(stringResource(FeatureSocialR.string.im_merchant_template_body_hint)) },
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("im_merchant_template_body_input"),
            )

            Text(
                text = stringResource(FeatureSocialR.string.im_merchant_template_placeholders_hint),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )

            ThemedFlowActionRow(
                horizontalSpacing = look.densityTokens.compactSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
            ) {
                listOf("{buyer}", "{item}", "{amount}").forEach { token ->
                    ThemedChip(
                        label = token,
                        onClick = { appendPlaceholder(token) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("im_merchant_template_placeholder_$token"),
                    )
                }
            }

            ThemedFlowActionRow(
                horizontalSpacing = look.densityTokens.compactSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
            ) {
                val canSave = labelInput.isNotBlank() && bodyInput.isNotBlank()
                ThemedButton(
                    onClick = {
                        onSaveTemplate(editingId, labelInput, bodyInput)
                        resetForm()
                    },
                    enabled = canSave,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("im_merchant_template_save_button"),
                ) {
                    Text(
                        text = if (editingId == null) {
                            stringResource(FeatureSocialR.string.im_merchant_templates_add_action)
                        } else {
                            stringResource(FeatureSocialR.string.im_merchant_templates_update_action)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (editingId != null) {
                    ThemedButton(
                        onClick = ::resetForm,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("im_merchant_template_cancel_edit_button"),
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.action_cancel),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            if (templates.isEmpty()) {
                Text(
                    text = stringResource(FeatureSocialR.string.im_merchant_templates_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("im_merchant_templates_manager_empty"),
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    templates.forEachIndexed { index, template ->
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.surfaceContainerLow,
                            shape = look.tileShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("im_merchant_template_row_${template.id}"),
                        ) {
                            val rowCs = MaterialTheme.colorScheme
                            AdaptiveContentActionRow(
                                contentPadding = PaddingValues(
                                    horizontal = density.sectionSpacing,
                                    vertical = look.densityTokens.compactSpacing,
                                ),
                                horizontalSpacing = look.densityTokens.compactSpacing,
                                verticalSpacing = look.densityTokens.compactSpacing,
                                content = {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                                    ) {
                                        Text(
                                            text = template.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = rowCs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Text(
                                            text = template.body,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = rowCs.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                },
                                actions = {
                                    var rowMenuExpanded by remember(template.id) { mutableStateOf(false) }
                                    Box {
                                        ThemedIconButton(
                                            onClick = { rowMenuExpanded = true },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("im_merchant_template_more_${template.id}"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.MoreVertical,
                                                contentDescription = "${stringResource(UiComponentsR.string.world_area_search_action_more)}: ${template.label}",
                                            )
                                        }
                                        ThemedDropdownMenu(
                                            expanded = rowMenuExpanded,
                                            onDismissRequest = { rowMenuExpanded = false },
                                            modifier = Modifier.testTag("im_merchant_template_menu_${template.id}"),
                                        ) {
                                            ThemedDropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = stringResource(FeatureSocialR.string.hop_itinerary_action_move_up),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = LinkpointIcons.Nav.ArrowUpward,
                                                        contentDescription = null,
                                                    )
                                                },
                                                enabled = index > 0,
                                                onClick = {
                                                    rowMenuExpanded = false
                                                    onMoveTemplate(template.id, -1)
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("im_merchant_template_move_up_${template.id}"),
                                            )
                                            ThemedDropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = stringResource(FeatureSocialR.string.hop_itinerary_action_move_down),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = LinkpointIcons.Nav.ArrowDownward,
                                                        contentDescription = null,
                                                    )
                                                },
                                                enabled = index < templates.lastIndex,
                                                onClick = {
                                                    rowMenuExpanded = false
                                                    onMoveTemplate(template.id, 1)
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("im_merchant_template_move_down_${template.id}"),
                                            )
                                            ThemedDropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = stringResource(FeatureSocialR.string.social_info_edit),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = LinkpointIcons.Action.Edit,
                                                        contentDescription = null,
                                                    )
                                                },
                                                onClick = {
                                                    rowMenuExpanded = false
                                                    editingId = template.id
                                                    labelInput = template.label
                                                    bodyInput = template.body
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("im_merchant_template_edit_${template.id}"),
                                            )
                                            ThemedDropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = stringResource(FeatureSocialR.string.im_merchant_template_delete_confirm_action),
                                                        color = cs.error,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = LinkpointIcons.Action.DeleteOutline,
                                                        contentDescription = null,
                                                        tint = cs.error,
                                                    )
                                                },
                                                onClick = {
                                                    rowMenuExpanded = false
                                                    pendingDeleteTemplate = template
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("im_merchant_template_delete_${template.id}"),
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    val activePendingDeleteTemplate = pendingDeleteTemplate?.let { pending ->
        templates.firstOrNull { it.id == pending.id }
    }
    activePendingDeleteTemplate?.let { target ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSocialR.string.im_merchant_template_delete_confirm_title),
            message = stringResource(FeatureSocialR.string.im_merchant_template_delete_confirm_message, target.label),
            confirmLabel = stringResource(FeatureSocialR.string.im_merchant_template_delete_confirm_action),
            onConfirm = {
                pendingDeleteTemplate = null
                if (editingId == target.id) resetForm()
                onDeleteTemplate(target.id)
            },
            onDismiss = { pendingDeleteTemplate = null },
            confirmTestTag = "im_merchant_template_delete_confirm",
            dismissTestTag = "im_merchant_template_delete_dismiss",
        )
    }
}

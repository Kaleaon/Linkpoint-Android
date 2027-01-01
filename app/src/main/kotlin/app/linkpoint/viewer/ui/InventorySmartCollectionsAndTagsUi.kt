package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.AddSmartCollectionResult
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import app.linkpoint.viewer.inventoryOrganizationController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.LocalInsideHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedOverflowCountBadge
import app.linkpoint.viewer.ui.components.ThemedRemovableTagChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSelectableChipGroup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.linkpointSelectableChipGroup
import app.linkpoint.viewer.ui.components.themedAudioCombinedClickable
import java.util.UUID

@StringRes
internal fun InventoryColorLabel.labelRes(): Int = when (this) {
    InventoryColorLabel.RED -> R.string.inventory_color_label_red
    InventoryColorLabel.ORANGE -> R.string.inventory_color_label_orange
    InventoryColorLabel.YELLOW -> R.string.inventory_color_label_yellow
    InventoryColorLabel.GREEN -> R.string.inventory_color_label_green
    InventoryColorLabel.BLUE -> R.string.inventory_color_label_blue
    InventoryColorLabel.PURPLE -> R.string.inventory_color_label_purple
    InventoryColorLabel.PINK -> R.string.inventory_color_label_pink
    InventoryColorLabel.GRAY -> R.string.inventory_color_label_gray
}

internal fun InventoryColorLabel.swatchColor(colorScheme: ColorScheme): Color = when (this) {
    InventoryColorLabel.RED -> colorScheme.error
    InventoryColorLabel.ORANGE -> colorScheme.tertiary
    InventoryColorLabel.YELLOW -> colorScheme.tertiaryContainer
    InventoryColorLabel.GREEN -> colorScheme.secondary
    InventoryColorLabel.BLUE -> colorScheme.primary
    InventoryColorLabel.PURPLE -> colorScheme.inversePrimary
    InventoryColorLabel.PINK -> colorScheme.errorContainer
    InventoryColorLabel.GRAY -> colorScheme.outline
}

internal fun InventoryColorLabel.containerTone(): ContainerTone = when (this) {
    InventoryColorLabel.RED -> ContainerTone.ERROR
    InventoryColorLabel.ORANGE -> ContainerTone.TERTIARY
    InventoryColorLabel.YELLOW -> ContainerTone.TERTIARY
    InventoryColorLabel.GREEN -> ContainerTone.SECONDARY
    InventoryColorLabel.BLUE -> ContainerTone.PRIMARY
    InventoryColorLabel.PURPLE -> ContainerTone.TERTIARY
    InventoryColorLabel.PINK -> ContainerTone.ERROR
    InventoryColorLabel.GRAY -> ContainerTone.SECONDARY
}

@Composable
internal fun InventorySmartCollection.localizedDisplayName(): String = when (id) {
    InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN -> stringResource(R.string.inventory_smart_collection_starter_demos)
    InventorySmartCollectionStore.STARTER_ID_UNPACKED_RECENTLY -> stringResource(R.string.inventory_smart_collection_starter_unpacked)
    InventorySmartCollectionStore.STARTER_ID_TRANSFERABLE_GIFTS -> stringResource(R.string.inventory_smart_collection_starter_gifts)
    else -> name
}

@Composable
internal fun InventorySmartCollectionsStrip(
    presets: List<InventorySmartCollection>,
    activePresetId: String?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = LocalLinkpointDensity.current.controlHorizontalPadding,
    onTogglePreset: (InventorySmartCollection) -> Unit,
    onManagePreset: (InventorySmartCollection) -> Unit,
) {
    if (presets.isEmpty()) return
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    val toggleLabel = stringResource(R.string.inventory_smart_collection_apply_action)
    val manageLabel = stringResource(R.string.inventory_smart_collection_manage_action)
    val groupLabel = stringResource(R.string.inventory_smart_collections_section_title)
    CompositionLocalProvider(LocalInsideHorizontalScrollStrip provides true) {
        LazyRow(
            modifier = modifier
                .fillMaxWidth()
                .linkpointSelectableChipGroup(groupContentDescription = groupLabel)
                .testTag("inventory_smart_collections_strip"),
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(presets, key = { it.id }) { preset ->
                val selected = preset.id == activePresetId
                val displayTitle = preset.localizedDisplayName()
                val colors = if (selected) {
                    cs.opaqueContainerColors(ContainerTone.PRIMARY)
                } else {
                    null
                }
                val chipModifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .linkpointBringIntoViewOnFocus()
                    .themedAudioCombinedClickable(
                        shape = LocalLinkpointLook.current.badgeShape,
                        drawBorder = false,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClickLabel = toggleLabel,
                        onLongClickLabel = if (preset.isStarter) null else manageLabel,
                        onClick = { onTogglePreset(preset) },
                        onLongClick = if (preset.isStarter) {
                            null
                        } else {
                            { onManagePreset(preset) }
                        },
                    )
                    .semantics { this.selected = selected }
                    .testTag("inventory_smart_collection_chip_${preset.id}")
                val chipSurface: @Composable () -> Unit = {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = colors?.container ?: cs.surfaceContainerHigh,
                        contentColor = colors?.content ?: cs.onSurface,
                        borderColor = if (selected) cs.primary else null,
                        enabled = enabled,
                        modifier = chipModifier,
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = density.listSpacing,
                                vertical = density.microSpacing,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                        ) {
                            Icon(
                                imageVector = if (selected) LinkpointIcons.Status.Confirm else LinkpointIcons.World.Bookmark,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (preset.isStarter) {
                    chipSurface()
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        chipSurface()
                        ThemedIconButton(
                            onClick = { onManagePreset(preset) },
                            enabled = enabled,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .linkpointBringIntoViewOnFocus()
                                .testTag("inventory_smart_collection_manage_${preset.id}"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Edit,
                                contentDescription = stringResource(
                                    R.string.inventory_smart_collection_manage_cd,
                                    displayTitle,
                                ),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun InventoryItemTagBadgesRow(
    entry: InventoryItemTagEntry?,
    modifier: Modifier = Modifier,
    maxVisibleTags: Int = 3,
    invertedOnPrimary: Boolean = false,
) {
    if (entry == null || entry.isEmpty) return
    val density = LocalLinkpointLook.current.densityTokens
    val badgeShape = LocalLinkpointLook.current.badgeShape
    val dotShape = LocalLinkpointLook.current.hudStatusIndicatorShape
    val cs = MaterialTheme.colorScheme
    val visibleLimit = maxVisibleTags.coerceAtLeast(0)
    val visibleTags = entry.tags.take(visibleLimit)
    val overflowCount = (entry.tags.size - visibleLimit).coerceAtLeast(0)
    val tagContainerColor = if (invertedOnPrimary) {
        cs.themedSurfaceTint(
            tint = cs.onPrimary,
            alpha = 0.18f,
            opaqueFallback = cs.primary,
            backdrops = listOf(cs.primary),
        )
    } else {
        cs.surfaceContainerHighest
    }
    val tagBorderColor = if (invertedOnPrimary) cs.onPrimary else null
    val tagTextColor = if (invertedOnPrimary) cs.onPrimary else cs.onSurfaceVariant
    ThemedFlowActionRow(
        modifier = modifier.testTag("inventory_item_tag_badges"),
        horizontalSpacing = density.microSpacing,
        verticalSpacing = density.microSpacing,
    ) {
        entry.colorLabel?.let { label ->
            val labelText = stringResource(label.labelRes())
            val swatch = label.swatchColor(cs)
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = badgeShape,
                containerColor = if (invertedOnPrimary) {
                    cs.themedSurfaceTint(
                        tint = cs.onPrimary,
                        alpha = 0.18f,
                        opaqueFallback = cs.primary,
                        backdrops = listOf(cs.primary),
                    )
                } else {
                    cs.themedSubtleContainerTint(label.containerTone(), alpha = 0.16f)
                },
                borderColor = if (invertedOnPrimary) cs.onPrimary else cs.themedBorderTint(swatch, alpha = 0.5f),
                modifier = Modifier.testTag("inventory_color_label_badge_${label.name.lowercase()}"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.padding(horizontal = density.microSpacing, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    if (invertedOnPrimary) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(dotShape)
                                .background(contentCs.onPrimary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(dotShape)
                                    .background(swatch),
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(dotShape)
                                .background(swatch),
                        )
                    }
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (invertedOnPrimary) contentCs.onPrimary else contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        visibleTags.forEach { tag ->
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = badgeShape,
                containerColor = tagContainerColor,
                borderColor = tagBorderColor,
                modifier = Modifier.testTag("inventory_tag_badge_$tag"),
            ) {
                Text(
                    text = "#$tag",
                    style = MaterialTheme.typography.labelSmall,
                    color = tagTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = density.microSpacing, vertical = 2.dp),
                )
            }
        }
        if (overflowCount > 0) {
            ThemedOverflowCountBadge(
                text = stringResource(R.string.inventory_tags_overflow_count, overflowCount),
                contentDescription = pluralStringResource(
                    R.plurals.inventory_tags_overflow_cd,
                    overflowCount,
                    overflowCount,
                ),
                shape = badgeShape,
                containerColor = tagContainerColor,
                contentColor = tagTextColor,
                borderColor = tagBorderColor,
                horizontalPadding = density.microSpacing,
                modifier = Modifier.testTag("inventory_tag_badge_overflow"),
            )
        }
    }
}

@Composable
internal fun SaveSmartCollectionDialog(
    userPresetCount: Int,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var nameInput by rememberSaveable { mutableStateOf("") }
    val atLimit = userPresetCount >= InventorySmartCollectionStore.MAX_USER_PRESETS
    val trimmed = nameInput.trim()
    val density = LocalLinkpointLook.current.densityTokens
    ThemedDialog(
        title = stringResource(R.string.inventory_smart_collection_save_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("inventory_save_smart_collection_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onSave(trimmed) },
                enabled = !atLimit && trimmed.isNotEmpty(),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_save_smart_collection_confirm"),
            ) {
                Text(stringResource(R.string.inventory_smart_collection_save_button))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        val limitMessage = stringResource(
            R.string.inventory_smart_collection_limit_reached,
            InventorySmartCollectionStore.MAX_USER_PRESETS,
        )
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            if (atLimit) {
                ThemedInlineStatusBanner(
                    message = limitMessage,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("inventory_save_smart_collection_limit_banner"),
                )
            } else {
                Text(
                    text = stringResource(R.string.inventory_smart_collection_save_helper),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ThemedTextField(
                value = nameInput,
                onValueChange = { raw ->
                    nameInput = raw.take(InventorySmartCollectionStore.MAX_PRESET_NAME_LENGTH)
                },
                enabled = !atLimit,
                isError = atLimit,
                errorMessage = if (atLimit) limitMessage else null,
                singleLine = true,
                label = { Text(stringResource(R.string.inventory_smart_collection_name_label)) },
                placeholder = { Text(stringResource(R.string.inventory_smart_collection_name_placeholder)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_save_smart_collection_name_input"),
            )
        }
    }
}

@Composable
internal fun ManageSmartCollectionDialog(
    preset: InventorySmartCollection,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var nameInput by rememberSaveable(preset.id) { mutableStateOf(preset.name) }
    val trimmed = nameInput.trim()
    val density = LocalLinkpointLook.current.densityTokens
    ThemedDialog(
        title = stringResource(R.string.inventory_smart_collection_manage_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("inventory_manage_smart_collection_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onRename(trimmed) },
                enabled = !preset.isStarter && trimmed.isNotEmpty() && trimmed != preset.name,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_manage_smart_collection_rename_confirm"),
            ) {
                Text(stringResource(R.string.inventory_smart_collection_rename_button))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            ThemedTextField(
                value = nameInput,
                onValueChange = { raw ->
                    nameInput = raw.take(InventorySmartCollectionStore.MAX_PRESET_NAME_LENGTH)
                },
                enabled = !preset.isStarter,
                singleLine = true,
                label = { Text(stringResource(R.string.inventory_smart_collection_name_label)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_manage_smart_collection_name_input"),
            )
            if (!preset.isStarter) {
                ThemedButton(
                    onClick = onDelete,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_manage_smart_collection_delete"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(density.listSpacing))
                    Text(stringResource(R.string.inventory_smart_collection_delete_button))
                }
            }
        }
    }
}

private val InventoryTagListSaver: Saver<List<String>, Any> = listSaver(
    save = { it },
    restore = { it },
)

private val NullableInventoryColorLabelSaver: Saver<InventoryColorLabel?, Any> = Saver(
    save = { it?.wireKey ?: "" },
    restore = { saved ->
        val raw = (saved as? String)?.takeIf { it.isNotEmpty() } ?: return@Saver null
        InventoryColorLabel.fromWireKey(raw)
    },
)

@Composable
internal fun InventoryItemTagEditorDialog(
    target: InventoryTarget,
    initialEntry: InventoryItemTagEntry?,
    suggestedTags: List<String>,
    onSave: (tags: List<String>, colorLabel: InventoryColorLabel?) -> Unit,
    onDismiss: () -> Unit,
) {
    var tags by rememberSaveable(
        target.id,
        stateSaver = InventoryTagListSaver,
    ) {
        mutableStateOf(initialEntry?.tags.orEmpty())
    }
    var selectedColor by rememberSaveable(
        target.id,
        stateSaver = NullableInventoryColorLabelSaver,
    ) {
        mutableStateOf(initialEntry?.colorLabel)
    }
    var tagInput by rememberSaveable(target.id) { mutableStateOf("") }
    val density = LocalLinkpointLook.current.densityTokens
    val normalizedDraft = InventoryItemTagEntry.normalizeTag(tagInput)
    val canAddTag = normalizedDraft != null &&
        tags.none { it.equals(normalizedDraft, ignoreCase = true) } &&
        tags.size < InventoryItemTagEntry.MAX_TAGS_PER_ITEM
    val remainingSuggestions = remember(suggestedTags, tags) {
        suggestedTags.filter { it !in tags }.take(10)
    }

    fun commitDraftTag(): List<String> {
        val draft = normalizedDraft ?: return tags
        if (!canAddTag) return tags
        val updated = tags + draft
        tags = updated
        tagInput = ""
        return updated
    }

    ThemedDialog(
        title = stringResource(R.string.inventory_tags_editor_title, target.name),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("inventory_item_tag_editor_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onSave(commitDraftTag(), selectedColor) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_item_tag_editor_save"),
            ) {
                Text(stringResource(R.string.social_info_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(density.sectionSpacing)) {
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                val colorSectionTitle = stringResource(R.string.inventory_tags_section_color_label)
                ThemedSectionTitle(
                    title = colorSectionTitle,
                    fillMaxWidth = true,
                )
                ThemedSelectableChipGroup(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inventory_tag_editor_color_group"),
                    groupContentDescription = colorSectionTitle,
                    horizontalSpacing = density.listSpacing,
                    verticalSpacing = density.microSpacing,
                ) {
                    ThemedChip(
                        selected = selectedColor == null,
                        role = Role.RadioButton,
                        onClick = { selectedColor = null },
                        label = {
                            Text(
                                text = stringResource(R.string.inventory_color_label_none),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_tag_editor_color_none"),
                    )
                    InventoryColorLabel.entries.forEach { label ->
                        val isSelected = selectedColor == label
                        val swatch = label.swatchColor(contentCs)
                        val text = stringResource(label.labelRes())
                        ThemedChip(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = { selectedColor = if (isSelected) null else label },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                        .background(swatch),
                                )
                            },
                            label = {
                                Text(
                                    text = text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_tag_editor_color_${label.name.lowercase()}"),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_tags_section_tags),
                    fillMaxWidth = true,
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.inventory_tags_count_summary,
                        tags.size,
                        tags.size,
                        InventoryItemTagEntry.MAX_TAGS_PER_ITEM,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("inventory_tag_editor_count"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedTextField(
                        value = tagInput,
                        onValueChange = { raw ->
                            tagInput = raw.take(InventoryItemTagEntry.MAX_TAG_LENGTH)
                        },
                        enabled = tags.size < InventoryItemTagEntry.MAX_TAGS_PER_ITEM,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = { val _ = commitDraftTag() },
                        ),
                        label = { Text(stringResource(R.string.inventory_tags_input_label)) },
                        placeholder = { Text(stringResource(R.string.inventory_tags_input_placeholder)) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_tag_editor_input"),
                    )
                    ThemedButton(
                        onClick = { val _ = commitDraftTag() },
                        enabled = canAddTag,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_tag_editor_add"),
                    ) {
                        Text(stringResource(R.string.inventory_tags_add_button))
                    }
                }
                if (tags.isNotEmpty()) {
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = density.listSpacing,
                        verticalSpacing = density.microSpacing,
                    ) {
                        tags.forEach { tag ->
                            ThemedRemovableTagChip(
                                label = "#$tag",
                                removeContentDescription = stringResource(R.string.inventory_tags_remove_cd, tag),
                                onRemove = { tags = tags - tag },
                                modifier = Modifier.testTag("inventory_tag_editor_chip_$tag"),
                            )
                        }
                    }
                }
                if (remainingSuggestions.isNotEmpty() && tags.size < InventoryItemTagEntry.MAX_TAGS_PER_ITEM) {
                    Text(
                        text = stringResource(R.string.inventory_tags_suggestions_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = density.listSpacing,
                        verticalSpacing = density.microSpacing,
                    ) {
                        remainingSuggestions.forEach { suggestion ->
                            ThemedActionChip(
                                onClick = {
                                    if (suggestion !in tags && tags.size < InventoryItemTagEntry.MAX_TAGS_PER_ITEM) {
                                        tags = tags + suggestion
                                    }
                                },
                                label = {
                                    Text(
                                        text = "#$suggestion",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_tag_editor_suggestion_$suggestion"),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Collects all folder and item UUIDs inside [folderId]'s subtree (optionally including [folderId] itself)
 * so permanent deletions can lazily prune orphaned local tags.
 */
internal fun collectSubtreeEntryIds(
    state: InventoryState,
    folderId: UUID,
    includeRootFolder: Boolean,
): Set<UUID> {
    val result = HashSet<UUID>()
    val stack = ArrayDeque<UUID>()
    val visited = HashSet<UUID>()
    stack.add(folderId)
    while (stack.isNotEmpty()) {
        val current = stack.removeLast()
        if (!visited.add(current)) continue
        if (includeRootFolder || current != folderId) {
            val _ = result.add(current)
        }
        state.items[current]?.forEach { item ->
            val _ = result.add(item.id)
        }
        state.children(current).forEach { child ->
            stack.add(child.id)
        }
    }
    return result
}

/**
 * Lazily prunes orphaned local item/folder tags after a permanent inventory deletion.
 */
internal fun pruneOrphanedInventoryTagsAsync(
    host: ViewerHost,
    removedIds: Set<UUID>,
) {
    if (removedIds.isEmpty()) return
    val controller = host.inventoryOrganizationController
    controller.ensureAccountBound(host.activeAccountKey())
    controller.pruneOrphanedTags(removedIds)
}

@Composable
internal fun InventorySmartCollectionAndTagModalsHost(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    filterState: InventoryFilterState,
) {
    with(uiState) {
        if (showSaveSmartCollectionDialog) {
            val userPresetCount = remember(smartCollections) { smartCollections.count { !it.isStarter } }
            SaveSmartCollectionDialog(
                userPresetCount = userPresetCount,
                onSave = { presetName ->
                    val spec = toSmartCollectionFilterSpec(
                        filterState = filterState,
                        selectedAssetTypes = selectedAssetTypes,
                        sortOrder = sortOrder,
                    )
                    showSaveSmartCollectionDialog = false
                    val controller = host.inventoryOrganizationController
                    controller.ensureAccountBound(host.activeAccountKey())
                    when (val result = controller.addSmartCollection(name = presetName, filterSpec = spec)) {
                        is AddSmartCollectionResult.Added -> {
                            activeSmartCollectionId = result.preset.id
                            activeSmartCollectionBaselineRecentWindow = if (filterState.tab == InventoryTab.RECENT) {
                                recentWindow
                            } else {
                                null
                            }
                            pendingSmartCollectionTabSwitchTarget = null
                            outfitNotice = ctx.getString(
                                R.string.inventory_smart_collection_saved_notice,
                                LocaleFormatters.isolateBidi(result.preset.name),
                            )
                        }

                        AddSmartCollectionResult.CapReached -> {
                            outfitNotice = ctx.getString(
                                R.string.inventory_smart_collection_limit_reached,
                                InventorySmartCollectionStore.MAX_USER_PRESETS,
                            )
                        }

                        AddSmartCollectionResult.BlankName -> Unit
                    }
                },
                onDismiss = { showSaveSmartCollectionDialog = false },
            )
        }
        managingSmartCollection?.let { preset ->
            ManageSmartCollectionDialog(
                preset = preset,
                onRename = { newName ->
                    managingSmartCollection = null
                    val controller = host.inventoryOrganizationController
                    controller.ensureAccountBound(host.activeAccountKey())
                    if (controller.renameSmartCollection(presetId = preset.id, newName = newName)) {
                        val normalizedName = InventorySmartCollectionStore.normalizePresetName(newName) ?: newName
                        outfitNotice = ctx.getString(
                            R.string.inventory_smart_collection_renamed_notice,
                            LocaleFormatters.isolateBidi(normalizedName),
                        )
                    }
                },
                onDelete = {
                    managingSmartCollection = null
                    if (activeSmartCollectionId == preset.id) {
                        clearActiveSmartCollection()
                    }
                    val controller = host.inventoryOrganizationController
                    controller.ensureAccountBound(host.activeAccountKey())
                    if (controller.deleteSmartCollection(presetId = preset.id)) {
                        outfitNotice = ctx.getString(
                            R.string.inventory_smart_collection_deleted_notice,
                            LocaleFormatters.isolateBidi(preset.name),
                        )
                    }
                },
                onDismiss = { managingSmartCollection = null },
            )
        }
        taggingTarget?.let { target ->
            val suggestedTags = remember(itemTags) {
                itemTags.values.asSequence().flatMap { it.tags.asSequence() }.distinct().sorted().toList()
            }
            InventoryItemTagEditorDialog(
                target = target,
                initialEntry = itemTags[target.id],
                suggestedTags = suggestedTags,
                onSave = { newTags, newColor ->
                    taggingTarget = null
                    val controller = host.inventoryOrganizationController
                    controller.ensureAccountBound(host.activeAccountKey())
                    controller.setItemTags(
                        targetId = target.id,
                        tags = newTags,
                        colorLabel = newColor,
                    )
                },
                onDismiss = { taggingTarget = null },
            )
        }
    }
}

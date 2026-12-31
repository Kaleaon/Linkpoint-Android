package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
fun outfitTagFacetLabelRes(facet: OutfitTagFacet): Int = when (facet) {
    OutfitTagFacet.BODY -> UiComponentsR.string.outfits_tag_facet_body
    OutfitTagFacet.HEAD -> UiComponentsR.string.outfits_tag_facet_head
    OutfitTagFacet.BRAND -> UiComponentsR.string.outfits_tag_facet_brand
    OutfitTagFacet.STYLE -> UiComponentsR.string.outfits_tag_facet_style
}

/** Collects distinct normalized outfit tags across a collection of outfits, ordered by facet then name. */
fun collectDistinctOutfitTags(tagsByOutfit: Collection<List<OutfitTag>>): List<OutfitTag> {
    val seen = LinkedHashMap<String, OutfitTag>()
    for (tagList in tagsByOutfit) {
        for (tag in tagList) {
            val normalized = OutfitTag.normalize(tag.facet, tag.value) ?: continue
            seen.putIfAbsent(normalized.canonicalKey, normalized)
        }
    }
    val collator = LocaleCollation.stringComparator()
    return seen.values.sortedWith(
        compareBy<OutfitTag> { it.facet.ordinal }
            .thenBy(collator) { it.value },
    )
}

/**
 * Filter chip row allowing residents to filter saved or offline outfits by a saved semantic tag.
 */
@Composable
fun OutfitTagFilterChipsRow(
    availableTags: List<OutfitTag>,
    selectedTag: OutfitTag?,
    onSelectTag: (OutfitTag?) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    if (availableTags.isEmpty()) return
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_tag_filter_row"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        if (selectedTag != null) {
            ThemedChip(
                selected = false,
                onClick = { onSelectTag(null) },
                label = { Text(stringResource(UiComponentsR.string.outfits_tag_filter_all), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_tag_filter_clear"),
            )
        }
        availableTags.forEach { tag ->
            val isSelected = selectedTag != null && tag.matchesTag(selectedTag)
            val facetLabel = stringResource(outfitTagFacetLabelRes(tag.facet))
            ThemedChip(
                selected = isSelected,
                onClick = { onSelectTag(if (isSelected) null else tag) },
                label = {
                    Text(
                        text = "$facetLabel: ${tag.value}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Tag,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_tag_chip_${tag.canonicalKey}"),
            )
        }
    }
}

/**
 * Compact badge row displaying assigned semantic tags on an outfit card.
 */
@Composable
fun OutfitTagBadgesRow(
    tags: List<OutfitTag>,
    modifier: Modifier = Modifier,
    maxVisible: Int = 4,
) {
    if (tags.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val badgeShape = LocalLinkpointLook.current.badgeShape
    val visible = tags.take(maxVisible)
    val overflow = (tags.size - visible.size).coerceAtLeast(0)
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        visible.forEach { tag ->
            val facetLabel = stringResource(outfitTagFacetLabelRes(tag.facet))
            ThemedSurface(
                shape = badgeShape,
                containerColor = cs.secondaryContainer,
                contentColor = cs.onSecondaryContainer,
                useDefaultBorder = false,
            ) {
                Text(
                    text = "$facetLabel: ${tag.value}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (overflow > 0) {
            ThemedSurface(
                shape = badgeShape,
                containerColor = cs.surfaceContainerHigh,
                contentColor = cs.onSurfaceVariant,
                useDefaultBorder = false,
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = "+$overflow",
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/**
 * Modal dialog for adding, editing, or removing structured semantic tags (`body`, `head`, `brand`,
 * `style`) on a saved outfit while enforcing the per-outfit tag count and length bounds.
 */
@Composable
fun OutfitTagEditorDialog(
    outfitName: String,
    initialTags: List<OutfitTag>,
    onSave: (List<OutfitTag>) -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    var selectedFacet by remember { mutableStateOf(OutfitTagFacet.BODY) }
    var draftValue by remember { mutableStateOf("") }
    var workingTags by remember(initialTags) { mutableStateOf(OutfitTag.normalizeList(initialTags)) }
    val atTagLimit = workingTags.size >= OutfitTag.MAX_TAGS_PER_OUTFIT

    fun addDraftTag() {
        if (atTagLimit) return
        val normalized = OutfitTag.normalize(selectedFacet, draftValue) ?: return
        workingTags = OutfitTag.normalizeList(workingTags + normalized)
        draftValue = ""
    }

    ThemedDialog(
        title = stringResource(UiComponentsR.string.outfits_tag_editor_title, outfitName),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("outfit_tag_editor_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = {
                    val pending = OutfitTag.normalize(selectedFacet, draftValue)
                    val finalTags = if (pending != null && workingTags.size < OutfitTag.MAX_TAGS_PER_OUTFIT) {
                        OutfitTag.normalizeList(workingTags + pending)
                    } else {
                        workingTags
                    }
                    onSave(finalTags)
                },
                modifier = Modifier.testTag("outfit_tag_editor_save"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("outfits_save_in_place", "Save")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.testTag("outfit_tag_editor_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                OutfitTagFacet.entries.forEach { facet ->
                    val selected = selectedFacet == facet
                    ThemedChip(
                        selected = selected,
                        onClick = { selectedFacet = facet },
                        label = { Text(stringResource(outfitTagFacetLabelRes(facet)), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("outfit_tag_facet_${facet.key}"),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedTextField(
                    value = draftValue,
                    onValueChange = { next ->
                        draftValue = next.take(OutfitTag.MAX_TAG_LENGTH)
                    },
                    singleLine = true,
                    enabled = !atTagLimit,
                    accessibilityLabel = stringResource(UiComponentsR.string.outfits_tag_editor_placeholder),
                    placeholder = {
                        Text(
                            text = stringResource(UiComponentsR.string.outfits_tag_editor_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("outfit_tag_editor_input"),
                )
                ThemedIconButton(
                    onClick = ::addDraftTag,
                    enabled = !atTagLimit && draftValue.isNotBlank(),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("outfit_tag_editor_add"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = stringResource(UiComponentsR.string.outfits_tag_editor_add_cd),
                    )
                }
            }
            Text(
                text = pluralStringResource(
                    UiComponentsR.plurals.outfits_tag_editor_count_hint,
                    workingTags.size,
                    workingTags.size,
                    OutfitTag.MAX_TAGS_PER_OUTFIT,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
            if (workingTags.isEmpty()) {
                Text(
                    text = stringResource(UiComponentsR.string.outfits_tag_editor_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    workingTags.forEach { tag ->
                        val facetLabel = stringResource(outfitTagFacetLabelRes(tag.facet))
                        ThemedChip(
                            selected = true,
                            onClick = {
                                workingTags = workingTags.filterNot { it.matchesTag(tag) }
                            },
                            label = { Text("$facetLabel: ${tag.value}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(UiComponentsR.string.outfits_tag_editor_remove_cd, tag.value),
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("outfit_tag_editor_item_${tag.canonicalKey}"),
                        )
                    }
                }
            }
        }
    }
}

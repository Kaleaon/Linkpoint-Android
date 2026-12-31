package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.OutfitCategoryFolderNode
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Resolves a saved category folder UUID string against [snapshot], returning `null` (root
 * `My Outfits`) if the folder no longer exists or was promoted to a wearable outfit.
 */
fun resolveEffectiveOutfitCategoryId(
    rawFolderId: String?,
    snapshot: OutfitsInventorySnapshot,
): UUID? {
    val parsed = rawFolderId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return null
    return parsed.takeIf { snapshot.categoryFolderById(it) != null }
}

/**
 * Selects the wearable outfits to display in browse mode (direct children of [currentCategoryId])
 * versus search/filter mode (all recursive wearable outfits across `My Outfits`).
 */
fun selectVisibleWearableOutfits(
    snapshot: OutfitsInventorySnapshot,
    currentCategoryId: UUID?,
    isSearchOrFilterActive: Boolean,
): List<InventoryFolder> = if (isSearchOrFilterActive) {
    snapshot.savedOutfitFolders
} else {
    snapshot.directWearableOutfits(currentCategoryId)
}

/**
 * Horizontal breadcrumb bar (`<- My Outfits > Formal > Evening`) rendered when browsing inside a
 * nested category subfolder under `My Outfits`.
 */
@Composable
fun OutfitsBreadcrumbBar(
    breadcrumbTrail: List<OutfitCategoryFolderNode>,
    onNavigateRoot: () -> Unit,
    onNavigateUp: () -> Unit,
    onNavigateToCategory: (UUID) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    if (breadcrumbTrail.isEmpty()) return
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val rootLabel = stringResource(UiComponentsR.string.outfits_folder_tree_root)
    val parentLabel = if (breadcrumbTrail.size > 1) {
        breadcrumbTrail[breadcrumbTrail.size - 2].folder.name
    } else {
        rootLabel
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_breadcrumb_bar"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = densityTokens.compactSpacing, vertical = densityTokens.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            ThemedIconButton(
                onClick = onNavigateUp,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${testTagPrefix}_breadcrumb_back"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.Back,
                    contentDescription = stringResource(UiComponentsR.string.outfits_folder_tree_back_cd, parentLabel),
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            LinkpointHorizontalScrollStrip(
                modifier = Modifier
                    .weight(1f)
                    .testTag("${testTagPrefix}_breadcrumb_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .linkpointBringIntoViewOnFocus()
                        .themedAudioClickable(role = Role.Button, onClick = onNavigateRoot)
                        .padding(horizontal = densityTokens.microSpacing)
                        .testTag("${testTagPrefix}_breadcrumb_root"),
                ) {
                    Text(
                        text = rootLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = contentCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                breadcrumbTrail.forEachIndexed { index, node ->
                    val isCurrent = index == breadcrumbTrail.lastIndex
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    if (isCurrent) {
                        Text(
                            text = node.folder.name,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(horizontal = densityTokens.microSpacing)
                                .testTag("${testTagPrefix}_breadcrumb_segment_${node.folder.id}"),
                        )
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .linkpointBringIntoViewOnFocus()
                                .themedAudioClickable(role = Role.Button) { onNavigateToCategory(node.folder.id) }
                                .padding(horizontal = densityTokens.microSpacing)
                                .testTag("${testTagPrefix}_breadcrumb_segment_${node.folder.id}"),
                        ) {
                            Text(
                                text = node.folder.name,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = contentCs.primary,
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

/**
 * Quick category filter chips above the lookbook grid allowing one-tap jumps to top-level
 * organizing subfolders under `My Outfits`.
 */
@Composable
fun OutfitsCategoryQuickChipsRow(
    topLevelCategories: List<OutfitCategoryFolderNode>,
    activeTopLevelCategoryId: UUID?,
    onSelectRoot: () -> Unit,
    onSelectCategory: (UUID) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    if (topLevelCategories.isEmpty()) return
    val densityTokens = LocalLinkpointLook.current.densityTokens
    LinkpointHorizontalScrollStrip(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_category_chips_row"),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedChip(
            label = stringResource(UiComponentsR.string.outfits_folder_tree_all_chip),
            checked = activeTopLevelCategoryId == null,
            onClick = onSelectRoot,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("${testTagPrefix}_category_chip_all"),
        )
        for (node in topLevelCategories) {
            ThemedChip(
                label = node.folder.name,
                checked = activeTopLevelCategoryId == node.folder.id,
                onClick = { onSelectCategory(node.folder.id) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_category_chip_${node.folder.id}"),
            )
        }
    }
}

/**
 * Navigable organizing category folder card (no Wear/Add/Remove/Pin actions) displaying the folder
 * name, recursive nested outfit count, and trailing chevron.
 */
@Composable
fun OutfitCategoryFolderCard(
    node: OutfitCategoryFolderNode,
    onOpenFolder: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val countLabel = pluralStringResource(
        UiComponentsR.plurals.outfits_folder_outfit_count,
        node.totalNestedOutfitCount,
        node.totalNestedOutfitCount,
    )

    ThemedCard(
        onClick = onOpenFolder,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .testTag("${testTagPrefix}_category_folder_${node.folder.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Inventory.Folder,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                Text(
                    text = node.folder.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = countLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("${testTagPrefix}_category_count_${node.folder.id}"),
                )
            }
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

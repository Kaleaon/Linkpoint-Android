package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip

private fun InventorySearchScope.labelRes(): Int = when (this) {
    InventorySearchScope.ALL -> ViewerResourceBridge.stringResByName("inventory_search_scope_all", "All")
    InventorySearchScope.NAME -> ViewerResourceBridge.stringResByName("inventory_search_scope_name", "Name")
    InventorySearchScope.DESCRIPTION -> ViewerResourceBridge.stringResByName("inventory_search_scope_description", "Description")
    InventorySearchScope.CREATOR -> ViewerResourceBridge.stringResByName("inventory_search_scope_creator", "Creator")
    InventorySearchScope.UUID -> ViewerResourceBridge.stringResByName("inventory_search_scope_uuid", "UUID")
}

/**
 * Horizontal strip of five accessible (>= 48dp touch height) search scope chips (`All`, `Name`,
 * `Description`, `Creator`, `UUID`) displayed below the inventory search bar when active.
 */
@Composable
fun InventorySearchScopeChipStrip(
    selectedScope: InventorySearchScope,
    enabled: Boolean,
    onSelectScope: (InventorySearchScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val itemSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    FocusableHorizontalStrip(
        scrollState = scrollState,
        modifier = modifier
            .fillMaxWidth()
            .testTag("inventory_search_scope_strip"),
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointDensity.current.microSpacing,
            vertical = 2.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (scope in InventorySearchScope.entries) {
            val isSelected = scope == selectedScope
            ThemedChip(
                label = stringResource(scope.labelRes()),
                onClick = { onSelectScope(scope) },
                icon = if (isSelected) LinkpointIcons.Status.Confirm else null,
                active = isSelected,
                selected = isSelected,
                enabled = enabled,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .stripFocusableItem()
                    .testTag("inventory_search_scope_${scope.name.lowercase()}"),
            )
        }
    }
}

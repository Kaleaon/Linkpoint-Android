package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LoginHeaderStyle
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenuBox
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.logo.LinkpointLogo

internal const val LOGIN_MODE_GRID = "grid"
internal const val LOGIN_MODE_OFFLINE = "offline"

internal fun resolveLoginModeTargetGridKey(
    modeId: String,
    currentGrid: Grid,
    lastOnlineGridKey: String,
    lastOfflineWorldKey: String,
    customGrids: List<Grid>,
): String = if (modeId == LOGIN_MODE_OFFLINE) {
    if (currentGrid.kind == DestinationKind.LINKPOINT_WORLD) {
        currentGrid.key
    } else {
        Grid.byKey(lastOfflineWorldKey, customGrids)
            .takeIf { it.kind == DestinationKind.LINKPOINT_WORLD }
            ?.key ?: Grid.MY_WORLD.key
    }
} else {
    if (currentGrid.kind == DestinationKind.LINDEN_GRID) {
        currentGrid.key
    } else {
        Grid.byKey(lastOnlineGridKey, customGrids)
            .takeIf { it.kind == DestinationKind.LINDEN_GRID }
            ?.key ?: Grid.AGNI.key
    }
}

internal class LoginGridSelectionState(
    initialLastOnlineGridKey: String,
    initialLastOfflineWorldKey: String,
) {
    var lastOnlineGridKey by mutableStateOf(initialLastOnlineGridKey)
    var lastOfflineWorldKey by mutableStateOf(initialLastOfflineWorldKey)

    fun recordCurrentGrid(grid: Grid) {
        if (grid.kind == DestinationKind.LINDEN_GRID) {
            lastOnlineGridKey = grid.key
        } else {
            lastOfflineWorldKey = grid.key
        }
    }

    fun resolveTargetForMode(modeId: String, currentGrid: Grid, customGrids: List<Grid>): String = resolveLoginModeTargetGridKey(modeId, currentGrid, lastOnlineGridKey, lastOfflineWorldKey, customGrids)

    fun resetDeletedGridReferences(deletedKey: String) {
        if (lastOnlineGridKey.equals(deletedKey, ignoreCase = true)) lastOnlineGridKey = Grid.AGNI.key
        if (lastOfflineWorldKey.equals(deletedKey, ignoreCase = true)) lastOfflineWorldKey = Grid.MY_WORLD.key
    }
}

@Composable
internal fun rememberLoginGridSelectionState(
    prefs: Prefs,
    customGrids: List<Grid>,
): LoginGridSelectionState {
    val initialKind = remember { Grid.byKey(prefs.gridKey, customGrids).kind }
    return rememberSaveable(
        saver = listSaver(
            save = { listOf(it.lastOnlineGridKey, it.lastOfflineWorldKey) },
            restore = { LoginGridSelectionState(it[0], it[1]) },
        ),
    ) {
        LoginGridSelectionState(
            initialLastOnlineGridKey = if (initialKind == DestinationKind.LINDEN_GRID) prefs.gridKey else Grid.AGNI.key,
            initialLastOfflineWorldKey = if (initialKind == DestinationKind.LINKPOINT_WORLD) prefs.gridKey else Grid.MY_WORLD.key,
        )
    }
}

internal fun resolveCustomGridDeletionFallback(
    customGrids: List<Grid>,
    deletedKey: String,
): Pair<Boolean, String> {
    val deletedWasOfflineWorld = customGrids.firstOrNull {
        it.key.equals(deletedKey, ignoreCase = true)
    }?.kind == DestinationKind.LINKPOINT_WORLD
    val fallbackKey = if (deletedWasOfflineWorld) Grid.MY_WORLD.key else Grid.AGNI.key
    return deletedWasOfflineWorld to fallbackKey
}

@Composable
internal fun LoginModeToggleBar(
    isOfflineMode: Boolean,
    onSelectLoginMode: (String) -> Unit,
) {
    val gridModeLabel = stringResource(R.string.shell_login_mode_grid)
    val offlineModeLabel = stringResource(R.string.shell_login_mode_offline)
    val modeEntries = remember(gridModeLabel, offlineModeLabel) {
        listOf(
            SubViewEntry(id = LOGIN_MODE_GRID, label = gridModeLabel),
            SubViewEntry(id = LOGIN_MODE_OFFLINE, label = offlineModeLabel),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = modeEntries,
        selectedId = if (isOfflineMode) LOGIN_MODE_OFFLINE else LOGIN_MODE_GRID,
        onSelect = onSelectLoginMode,
        hideOnLcars = false,
        scrollable = false,
        testTagProvider = { "login_mode_${it.id}" },
    )
}

@Composable
internal fun LoginOfflineWorldsSelector(
    grid: Grid,
    offlineCustomWorlds: List<Grid>,
    working: Boolean,
    onSelectGrid: (String) -> Unit,
    onDeleteCustomGrid: (String) -> Unit,
) {
    if (offlineCustomWorlds.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup(),
        horizontalSpacing = densityTokens.listSpacing,
        verticalSpacing = densityTokens.listSpacing,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        for (world in Grid.OFFLINE_PRESETS) {
            ThemedChip(
                label = world.label,
                stateDescription = stringResource(R.string.shell_login_world_seed, world.worldSeed),
                selected = world.key.equals(grid.key, ignoreCase = true),
                role = Role.Tab,
                enabled = !working,
                onClick = { onSelectGrid(world.key) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("login_preset_grid_${world.key}"),
            )
        }
        for (world in offlineCustomWorlds) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ThemedChip(
                    label = world.label,
                    stateDescription = stringResource(R.string.shell_login_world_seed, world.worldSeed),
                    selected = world.key.equals(grid.key, ignoreCase = true),
                    role = Role.Tab,
                    enabled = !working,
                    onClick = { onSelectGrid(world.key) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("login_custom_grid_${world.key}"),
                )
                ThemedIconButton(
                    onClick = { onDeleteCustomGrid(world.key) },
                    enabled = !working,
                    modifier = Modifier.size(48.dp).testTag("login_delete_grid_${world.key}"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Trash,
                        contentDescription = stringResource(R.string.shell_login_delete_grid_cd, world.label),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun LoginOfflineBrowseButton(
    hasOfflineData: Boolean,
    working: Boolean,
    onOpenOfflineHub: () -> Unit,
) {
    if (!hasOfflineData) return
    ThemedButton(
        onClick = onOpenOfflineHub,
        enabled = !working,
        variant = ThemedButtonVariant.TONAL,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("login_browse_offline_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Status.CloudOffline,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.listSpacing))
        Text(stringResource(R.string.shell_login_browse_offline))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColumnScope.LoginSavedAccountsSection(
    savedAccounts: List<SavedAccountProfile>,
    customGrids: List<Grid>,
    gridKey: String,
    name: String,
    working: Boolean,
    onSelectAccount: (SavedAccountProfile, Boolean) -> Unit,
    onSelectCustomProfile: () -> Unit,
    onRequestRemoveAccount: (SavedAccountProfile, String) -> Unit,
) {
    if (savedAccounts.isEmpty()) return
    val densityTokens = LocalLinkpointLook.current.densityTokens
    var expanded by remember { mutableStateOf(false) }
    val activeAccount = savedAccounts.firstOrNull { account ->
        LoginSavedAccountRemovalLogic.matchesAccount(
            gridKey = gridKey,
            residentName = name,
            profile = account,
        )
    }
    val customProfileLabel = stringResource(R.string.shell_login_custom_profile)
    val activeGridLabel = activeAccount?.let { Grid.byKey(it.gridKey, customGrids).label }
    val displayValue = if (activeAccount != null && activeGridLabel != null) {
        "${activeAccount.residentName} · $activeGridLabel"
    } else {
        customProfileLabel
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { if (!working) expanded = it },
            modifier = Modifier.weight(1f),
        ) {
            ThemedTextField(
                value = displayValue,
                onValueChange = {},
                readOnly = true,
                enabled = !working,
                singleLine = true,
                label = { Text(stringResource(R.string.shell_login_saved_accounts)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth()
                    .testTag("login_saved_accounts_selector"),
            )
            ThemedExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                ThemedDropdownMenuItem(
                    text = { Text(customProfileLabel) },
                    onClick = {
                        expanded = false
                        onSelectCustomProfile()
                    },
                    modifier = Modifier.testTag("login_saved_account_custom"),
                )
                ThemedHorizontalDivider()
                for (account in savedAccounts) {
                    val selected = LoginSavedAccountRemovalLogic.matchesAccount(
                        gridKey = gridKey,
                        residentName = name,
                        profile = account,
                    )
                    val accGridLabel = Grid.byKey(account.gridKey, customGrids).label
                    ThemedDropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.SwitchAccount,
                                contentDescription = null,
                            )
                        },
                        text = {
                            Text(
                                text = "${account.residentName} · $accGridLabel",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = {
                            expanded = false
                            onSelectAccount(account, selected)
                        },
                        modifier = Modifier.testTag("login_saved_account_${account.gridKey}_${account.residentName}"),
                    )
                }
            }
        }
        if (activeAccount != null && activeGridLabel != null) {
            val removeAccountCd = stringResource(
                R.string.shell_login_remove_account_cd,
                activeAccount.residentName,
            )
            ThemedButton(
                onClick = { onRequestRemoveAccount(activeAccount, activeGridLabel) },
                enabled = !working,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = removeAccountCd }
                    .testTag("login_remove_account_${activeAccount.gridKey}_${activeAccount.residentName}"),
            ) {
                Text(stringResource(R.string.shell_login_remove_profile))
            }
        }
    }
}

@Composable
internal fun LoginAddCustomGridAction(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val resolvedLook = LocalLinkpointLook.current
    val tileLabel = stringResource(R.string.shell_login_add_custom_tile)
    val addCustomCd = stringResource(R.string.shell_login_add_custom_grid)
    if (!resolvedLook.chipsEnabled) {
        ThemedChip(
            onClick = onClick,
            label = {
                Text(
                    text = tileLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            selected = null,
            enabled = enabled,
            compactHairline = true,
            modifier = modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = addCustomCd
                }
                .testTag("login_add_custom_grid"),
        )
    } else {
        ThemedHudChip(
            label = tileLabel,
            contentDescription = addCustomCd,
            enabled = enabled,
            onClick = onClick,
            modifier = modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("login_add_custom_grid"),
        )
    }
}

@Composable
internal fun LoginBrandLockup(
    brandHeader: String,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val stackBrandHeader = currentEffectiveFontScale() >= 1.5f
    val brandTextBlock: @Composable (Modifier) -> Unit = { blockModifier ->
        Column(blockModifier) {
            val context = LocalContext.current
            val appVersion = remember(context) { AppVersion.read(context) }
            val typography = MaterialTheme.typography
            val isEditorialHeader = look.loginHeaderStyle == LoginHeaderStyle.EDITORIAL_RULES
            Text(
                text = brandHeader,
                style = if (isEditorialHeader) {
                    LayoutPacks.editorialMastheadTitleStyle(layout, typography)
                } else {
                    typography.headlineMedium
                },
                color = cs.primary,
                modifier = Modifier.linkpointHeading(),
            )
            Text(
                text = "${ViewerIdentity.CHANNEL} ${appVersion.versionName}",
                style = if (isEditorialHeader) {
                    LayoutPacks.editorialMastheadSubtitleStyle(layout, typography)
                } else {
                    typography.labelMedium
                },
                color = cs.onSurfaceVariant,
            )
        }
    }
    if (stackBrandHeader) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            LinkpointLogo(modifier = Modifier.size(78.dp))
            brandTextBlock(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
        ) {
            LinkpointLogo(modifier = Modifier.size(78.dp))
            brandTextBlock(Modifier.weight(1f))
        }
    }
}

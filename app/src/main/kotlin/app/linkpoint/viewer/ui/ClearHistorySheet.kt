package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.viewer.ClearHistoryCategory
import app.linkpoint.viewer.ClearHistoryCountsSnapshot
import app.linkpoint.viewer.ClearHistoryRequest
import app.linkpoint.viewer.ClearHistoryResult
import app.linkpoint.viewer.ClearHistoryScope
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.clearSelectedHistory
import app.linkpoint.viewer.loadClearHistorySnapshot
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Default checked categories when opening Clear History.
 *
 * Keeps [ClearHistoryCategory.SAVED_PASSWORDS] (and [ClearHistoryCategory.LINDEN_TRANSACTIONS])
 * unchecked by default to prevent accidental credential or financial ledger loss, and never
 * selects categories that currently hold zero items.
 */
internal fun defaultClearHistorySelection(
    snapshot: ClearHistoryCountsSnapshot,
): Set<ClearHistoryCategory> = buildSet {
    if (snapshot.hasData(ClearHistoryCategory.TELEPORT_HISTORY)) {
        val _ = add(ClearHistoryCategory.TELEPORT_HISTORY)
    }
    if (snapshot.hasData(ClearHistoryCategory.SYSTEM_SEARCH_INDEX)) {
        val _ = add(ClearHistoryCategory.SYSTEM_SEARCH_INDEX)
    }
    if (snapshot.hasData(ClearHistoryCategory.CHAT_IM_LOGS)) {
        val _ = add(ClearHistoryCategory.CHAT_IM_LOGS)
    }
    if (snapshot.hasData(ClearHistoryCategory.WEB_MEDIA_COOKIES)) {
        val _ = add(ClearHistoryCategory.WEB_MEDIA_COOKIES)
    }
}

/**
 * Drops any selected categories that no longer hold data after switching scopes or refreshing
 * live counts, while keeping the user's explicit toggles for populated rows intact.
 */
internal fun reconcileClearHistorySelection(
    current: Set<ClearHistoryCategory>,
    snapshot: ClearHistoryCountsSnapshot,
): Set<ClearHistoryCategory> = current.filterTo(LinkedHashSet()) { snapshot.hasData(it) }

internal const val CLEAR_HISTORY_SHEET_TAG = "clear_history_sheet"
internal const val CLEAR_HISTORY_CLOSE_TAG = "clear_history_close"
internal const val CLEAR_HISTORY_SCOPE_SELECTOR_TAG = "clear_history_scope_selector"
internal const val CLEAR_HISTORY_SCOPE_ACTIVE_TAG = "clear_history_scope_active"
internal const val CLEAR_HISTORY_SCOPE_ALL_TAG = "clear_history_scope_all"
internal const val CLEAR_HISTORY_CANCEL_TAG = "clear_history_cancel"
internal const val CLEAR_HISTORY_CONFIRM_TAG = "clear_history_confirm"

internal fun clearHistoryRowTestTag(category: ClearHistoryCategory): String = when (category) {
    ClearHistoryCategory.TELEPORT_HISTORY -> "clear_history_row_teleports"
    ClearHistoryCategory.SYSTEM_SEARCH_INDEX -> "clear_history_row_search_index"
    ClearHistoryCategory.CHAT_IM_LOGS -> "clear_history_row_chat_logs"
    ClearHistoryCategory.LINDEN_TRANSACTIONS -> "clear_history_row_linden_tx"
    ClearHistoryCategory.WEB_MEDIA_COOKIES -> "clear_history_row_web_cookies"
    ClearHistoryCategory.SAVED_PASSWORDS -> "clear_history_row_saved_passwords"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClearHistorySheet(
    host: ViewerHost,
    onDismissRequest: () -> Unit,
    onCleared: (String) -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val coroutineScope = rememberCoroutineScope()

    val activeGridLabel by host.activeGridDisplayLabel.collectAsStateWithLifecycle()
    val recentTeleports by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val savedPasswordsCount by host.savedPasswordCount.collectAsStateWithLifecycle()
    val lindenEntries by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }

    var scope by rememberSaveable { mutableStateOf(ClearHistoryScope.ACTIVE_GRID) }
    var snapshot by remember {
        mutableStateOf(
            ClearHistoryCountsSnapshot(
                scope = scope,
                activeGridLabel = activeGridLabel,
                teleportHistoryCount = recentTeleports.size,
                lindenTransactionCount = lindenEntries.size,
                savedPasswordCount = savedPasswordsCount,
            ),
        )
    }
    var initializedSelection by remember { mutableStateOf(false) }
    var selectedCategories by remember { mutableStateOf<Set<ClearHistoryCategory>>(emptySet()) }
    var isClearing by remember { mutableStateOf(false) }

    LaunchedEffect(scope, activeGridLabel, recentTeleports.size, savedPasswordsCount, lindenEntries.size) {
        val loaded = host.loadClearHistorySnapshot(scope)
        snapshot = loaded
        selectedCategories = if (!initializedSelection) {
            initializedSelection = true
            defaultClearHistorySelection(loaded)
        } else {
            reconcileClearHistorySelection(selectedCategories, loaded)
        }
    }

    val effectiveSelection = remember(selectedCategories, snapshot) {
        reconcileClearHistorySelection(selectedCategories, snapshot)
    }
    val selectedCount = effectiveSelection.size
    val destructiveContent = ColorContrast.bestOnColor(
        container = cs.error,
        preferred = cs.onError,
        alternate = cs.onSurface,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )

    val displayGridLabel = snapshot.activeGridLabel.ifBlank { activeGridLabel }
    val activeScopeLabel = stringResource(R.string.settings_clear_history_scope_active, displayGridLabel)
    val allScopeLabel = stringResource(R.string.settings_clear_history_scope_all)

    ThemedBottomSheet(
        onDismissRequest = { if (!isClearing) onDismissRequest() },
        title = stringResource(R.string.settings_clear_history_title),
        subtitle = stringResource(R.string.settings_clear_history_sheet_subtitle),
        onClose = { if (!isClearing) onDismissRequest() },
        closeTestTag = CLEAR_HISTORY_CLOSE_TAG,
        closeContentDescription = stringResource(R.string.settings_clear_history_close_cd),
        canDismiss = !isClearing,
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag(CLEAR_HISTORY_SHEET_TAG),
        footer = {
            AdaptiveActionButtonGroup(
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.compactSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = onDismissRequest,
                    enabled = !isClearing,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(CLEAR_HISTORY_CANCEL_TAG),
                ) {
                    Text(
                        text = stringResource(R.string.settings_clear_history_cancel),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = {
                        if (isClearing || effectiveSelection.isEmpty()) return@ThemedButton
                        isClearing = true
                        val _ = coroutineScope.launch {
                            try {
                                val result = host.clearSelectedHistory(
                                    ClearHistoryRequest(
                                        scope = scope,
                                        categories = effectiveSelection,
                                    ),
                                )
                                val summary = formatClearHistorySummary(context, result)
                                onCleared(summary)
                                onDismissRequest()
                            } catch (ce: CancellationException) {
                                throw ce
                            } finally {
                                isClearing = false
                            }
                        }
                    },
                    enabled = selectedCount > 0 && !isClearing,
                    variant = ThemedButtonVariant.PRIMARY,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = destructiveContent,
                    ),
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(CLEAR_HISTORY_CONFIRM_TAG),
                ) {
                    Text(
                        text = when {
                            isClearing -> stringResource(R.string.settings_clear_history_clearing)

                            selectedCount == 0 -> stringResource(R.string.settings_clear_history_confirm_none)

                            else -> pluralStringResource(
                                R.plurals.settings_clear_history_confirm_categories,
                                selectedCount,
                                selectedCount,
                            )
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) {
        ThemedSegmentedSelector(
            options = listOf(
                ThemedSegmentedOption(
                    value = ClearHistoryScope.ACTIVE_GRID,
                    label = activeScopeLabel,
                    testTag = CLEAR_HISTORY_SCOPE_ACTIVE_TAG,
                ),
                ThemedSegmentedOption(
                    value = ClearHistoryScope.ALL_GRIDS,
                    label = allScopeLabel,
                    testTag = CLEAR_HISTORY_SCOPE_ALL_TAG,
                ),
            ),
            selectedValue = scope,
            onSelect = { next ->
                if (!isClearing) {
                    scope = next
                }
            },
            fillMaxWidth = true,
            minTouchTargetHeight = 48.dp,
            containerTestTag = CLEAR_HISTORY_SCOPE_SELECTOR_TAG,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(density.listSpacing))
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Column(modifier = Modifier.fillMaxWidth()) {
            ClearHistoryCategoryRow(
                category = ClearHistoryCategory.TELEPORT_HISTORY,
                title = stringResource(R.string.settings_clear_history_cat_teleports),
                summary = null,
                trailingText = pluralStringResource(
                    R.plurals.settings_clear_history_count_locations,
                    snapshot.teleportHistoryCount,
                    snapshot.teleportHistoryCount,
                ),
                hasData = snapshot.hasData(ClearHistoryCategory.TELEPORT_HISTORY),
                checked = ClearHistoryCategory.TELEPORT_HISTORY in effectiveSelection,
                enabled = !isClearing && snapshot.hasData(ClearHistoryCategory.TELEPORT_HISTORY),
                onCheckedChange = { checked ->
                    selectedCategories = toggleCategory(selectedCategories, ClearHistoryCategory.TELEPORT_HISTORY, checked)
                },
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ClearHistoryCategoryRow(
                category = ClearHistoryCategory.SYSTEM_SEARCH_INDEX,
                title = stringResource(R.string.settings_clear_history_cat_search_index),
                summary = null,
                trailingText = pluralStringResource(
                    R.plurals.settings_clear_history_count_items,
                    snapshot.systemSearchIndexCount,
                    snapshot.systemSearchIndexCount,
                ),
                hasData = snapshot.hasData(ClearHistoryCategory.SYSTEM_SEARCH_INDEX),
                checked = ClearHistoryCategory.SYSTEM_SEARCH_INDEX in effectiveSelection,
                enabled = !isClearing && snapshot.hasData(ClearHistoryCategory.SYSTEM_SEARCH_INDEX),
                onCheckedChange = { checked ->
                    selectedCategories = toggleCategory(selectedCategories, ClearHistoryCategory.SYSTEM_SEARCH_INDEX, checked)
                },
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ClearHistoryCategoryRow(
                category = ClearHistoryCategory.CHAT_IM_LOGS,
                title = stringResource(R.string.settings_clear_history_cat_chat_logs),
                summary = stringResource(R.string.settings_clear_history_sub_active_account),
                trailingText = pluralStringResource(
                    R.plurals.settings_clear_history_count_messages,
                    snapshot.chatLogMessageCount,
                    snapshot.chatLogMessageCount,
                ),
                hasData = snapshot.hasData(ClearHistoryCategory.CHAT_IM_LOGS),
                checked = ClearHistoryCategory.CHAT_IM_LOGS in effectiveSelection,
                enabled = !isClearing && snapshot.hasData(ClearHistoryCategory.CHAT_IM_LOGS),
                onCheckedChange = { checked ->
                    selectedCategories = toggleCategory(selectedCategories, ClearHistoryCategory.CHAT_IM_LOGS, checked)
                },
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ClearHistoryCategoryRow(
                category = ClearHistoryCategory.LINDEN_TRANSACTIONS,
                title = stringResource(R.string.settings_clear_history_cat_linden_tx),
                summary = stringResource(R.string.settings_clear_history_sub_active_account),
                trailingText = pluralStringResource(
                    R.plurals.settings_clear_history_count_entries,
                    snapshot.lindenTransactionCount,
                    snapshot.lindenTransactionCount,
                ),
                hasData = snapshot.hasData(ClearHistoryCategory.LINDEN_TRANSACTIONS),
                checked = ClearHistoryCategory.LINDEN_TRANSACTIONS in effectiveSelection,
                enabled = !isClearing && snapshot.hasData(ClearHistoryCategory.LINDEN_TRANSACTIONS),
                onCheckedChange = { checked ->
                    selectedCategories = toggleCategory(selectedCategories, ClearHistoryCategory.LINDEN_TRANSACTIONS, checked)
                },
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ClearHistoryCategoryRow(
                category = ClearHistoryCategory.WEB_MEDIA_COOKIES,
                title = stringResource(R.string.settings_clear_history_cat_web_cookies),
                summary = stringResource(R.string.settings_clear_history_sub_web_cookies),
                trailingText = AssetCacheManager.formatBytes(snapshot.webViewBytes),
                hasData = snapshot.hasData(ClearHistoryCategory.WEB_MEDIA_COOKIES),
                checked = ClearHistoryCategory.WEB_MEDIA_COOKIES in effectiveSelection,
                enabled = !isClearing && snapshot.hasData(ClearHistoryCategory.WEB_MEDIA_COOKIES),
                onCheckedChange = { checked ->
                    selectedCategories = toggleCategory(selectedCategories, ClearHistoryCategory.WEB_MEDIA_COOKIES, checked)
                },
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ClearHistoryCategoryRow(
                category = ClearHistoryCategory.SAVED_PASSWORDS,
                title = stringResource(R.string.settings_clear_history_cat_saved_passwords),
                summary = stringResource(R.string.settings_clear_history_sub_saved_passwords),
                trailingText = pluralStringResource(
                    R.plurals.settings_clear_history_count_accounts,
                    snapshot.savedPasswordCount,
                    snapshot.savedPasswordCount,
                ),
                hasData = snapshot.hasData(ClearHistoryCategory.SAVED_PASSWORDS),
                checked = ClearHistoryCategory.SAVED_PASSWORDS in effectiveSelection,
                enabled = !isClearing && snapshot.hasData(ClearHistoryCategory.SAVED_PASSWORDS),
                onCheckedChange = { checked ->
                    selectedCategories = toggleCategory(selectedCategories, ClearHistoryCategory.SAVED_PASSWORDS, checked)
                },
            )
        }
    }
}

@Composable
private fun ClearHistoryCategoryRow(
    category: ClearHistoryCategory,
    title: String,
    summary: String?,
    trailingText: String,
    hasData: Boolean,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    ThemedCheckboxRow(
        title = title,
        summary = summary,
        checked = checked && hasData,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = Modifier.testTag(clearHistoryRowTestTag(category)),
        trailingContent = {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = if (enabled) cs.onSurfaceVariant else stateTokens.listRowDisabledIconColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

private fun toggleCategory(
    current: Set<ClearHistoryCategory>,
    category: ClearHistoryCategory,
    checked: Boolean,
): Set<ClearHistoryCategory> = if (checked) current + category else current - category

private fun formatClearHistorySummary(
    context: android.content.Context,
    result: ClearHistoryResult,
): String {
    val labels = result.clearedCategories.map { category ->
        when (category) {
            ClearHistoryCategory.TELEPORT_HISTORY -> context.getString(R.string.settings_clear_history_cat_teleports)
            ClearHistoryCategory.SYSTEM_SEARCH_INDEX -> context.getString(R.string.settings_clear_history_cat_search_index)
            ClearHistoryCategory.CHAT_IM_LOGS -> context.getString(R.string.settings_clear_history_cat_chat_logs)
            ClearHistoryCategory.LINDEN_TRANSACTIONS -> context.getString(R.string.settings_clear_history_cat_linden_tx)
            ClearHistoryCategory.WEB_MEDIA_COOKIES -> context.getString(R.string.settings_clear_history_cat_web_cookies)
            ClearHistoryCategory.SAVED_PASSWORDS -> context.getString(R.string.settings_clear_history_cat_saved_passwords)
        }
    }
    val scopeLabel = when (result.scope) {
        ClearHistoryScope.ACTIVE_GRID -> context.getString(
            R.string.settings_clear_history_scope_active,
            result.activeGridLabel,
        )

        ClearHistoryScope.ALL_GRIDS -> context.getString(R.string.settings_clear_history_scope_all)
    }
    return context.getString(
        R.string.settings_clear_history_summary_done,
        labels.joinToString(", "),
        scopeLabel,
    )
}

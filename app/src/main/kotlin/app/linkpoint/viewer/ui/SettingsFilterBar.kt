package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import java.text.Normalizer
import java.util.Locale

private val COMBINING_DIACRITICAL_MARKS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
private val SEARCH_TOKEN_SPLIT_REGEX = Regex("\\s+")

internal fun normalizeSettingsSearchText(
    text: String,
    locale: Locale = Locale.getDefault(),
): String {
    val lowered = text.lowercase(locale)
    val decomposed = Normalizer.normalize(lowered, Normalizer.Form.NFD)
    return COMBINING_DIACRITICAL_MARKS_REGEX.replace(decomposed, "")
}

internal fun settingsPanelExpandedStateForFilter(
    selectedCategory: SettingsPanelCategory?,
    searchQuery: String,
    matchingDescriptors: List<SettingsPanelDescriptor>,
    descriptors: List<SettingsPanelDescriptor> = SETTINGS_PANEL_DESCRIPTORS,
): Map<String, Boolean> {
    if (selectedCategory == null && searchQuery.isBlank()) {
        return defaultSettingsPanelExpandedState(descriptors)
    }
    val expandedKeys = if (searchQuery.isNotBlank()) {
        matchingDescriptors.mapTo(HashSet()) { it.key }
    } else {
        filterSettingsPanelsByCategory(descriptors, selectedCategory).mapTo(HashSet()) { it.key }
    }
    return descriptors.associate { descriptor ->
        descriptor.key to (descriptor.defaultExpanded || descriptor.key in expandedKeys)
    }
}

internal fun filterSettingsPanelsByCategory(
    descriptors: List<SettingsPanelDescriptor>,
    category: SettingsPanelCategory?,
): List<SettingsPanelDescriptor> = if (category == null) {
    descriptors
} else {
    descriptors.filter { it.category == category }
}

internal fun settingsCategoryPillTag(category: SettingsPanelCategory?): String = when (category) {
    null -> "settings_category_pill_all"
    SettingsPanelCategory.APPEARANCE -> "settings_category_pill_appearance"
    SettingsPanelCategory.ACCOUNT_SAFETY -> "settings_category_pill_account_safety"
    SettingsPanelCategory.CHAT_ALERTS -> "settings_category_pill_chat_alerts"
    SettingsPanelCategory.AUDIO_AND_VOICE -> "settings_category_pill_audio_voice"
    SettingsPanelCategory.GRAPHICS_CONTROLS -> "settings_category_pill_graphics_controls"
    SettingsPanelCategory.CONNECTIONS_INTEGRATIONS -> "settings_category_pill_connections_integrations"
    SettingsPanelCategory.SYSTEM_DATA -> "settings_category_pill_system_data"
}

internal fun filterSettingsPanels(
    descriptors: List<SettingsPanelDescriptor>,
    query: String,
    titleProvider: (SettingsPanelDescriptor) -> String,
    subtitleProvider: (SettingsPanelDescriptor) -> String = { "" },
    keywordsProvider: (SettingsPanelDescriptor) -> String = { "" },
    categoryProvider: (SettingsPanelDescriptor) -> String = { "" },
    locale: Locale = Locale.getDefault(),
): List<SettingsPanelDescriptor> {
    val tokens = normalizeSettingsSearchText(query.trim(), locale)
        .split(SEARCH_TOKEN_SPLIT_REGEX)
        .filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return descriptors
    return descriptors.filter { descriptor ->
        val searchable = normalizeSettingsSearchText(
            buildString {
                append(titleProvider(descriptor))
                append(' ')
                append(subtitleProvider(descriptor))
                val localizedKeywords = keywordsProvider(descriptor)
                if (localizedKeywords.isNotEmpty()) {
                    append(' ')
                    append(localizedKeywords)
                }
                for (keyword in descriptor.keywords) {
                    append(' ')
                    append(keyword)
                }
                // Category is searchable too (pc searchable-preferences
                // parity): "storage"/"connectivity"/"integrations" name
                // no panel title or keyword, so without this they found
                // nothing even though every panel carries a category.
                append(' ')
                append(descriptor.category.name)
                val localizedCategory = categoryProvider(descriptor)
                if (localizedCategory.isNotEmpty()) {
                    append(' ')
                    append(localizedCategory)
                }
            },
            locale,
        )
        tokens.all { token -> searchable.contains(token) }
    }
}

internal fun resolveSettingsPanelIndex(
    descriptors: List<SettingsPanelDescriptor>,
    targetKey: String,
): Int = descriptors.indexOfFirst { it.key == targetKey }

internal fun defaultSettingsPanelExpandedState(
    descriptors: List<SettingsPanelDescriptor> = SETTINGS_PANEL_DESCRIPTORS,
): Map<String, Boolean> = descriptors.associate { it.key to it.defaultExpanded }

internal fun isSettingsPanelExpanded(
    descriptor: SettingsPanelDescriptor,
    selectedCategory: SettingsPanelCategory?,
    searchQuery: String,
    manualOverrides: Map<String, Boolean>,
): Boolean {
    if (!descriptor.collapsible) return true
    manualOverrides[descriptor.key]?.let { return it }
    if (selectedCategory != null || searchQuery.isNotBlank()) return true
    return descriptor.defaultExpanded
}

internal fun resolveSettingsLazyListIndex(
    descriptors: List<SettingsPanelDescriptor>,
    targetKey: String,
    headerFoldedInList: Boolean,
): Int {
    val panelIndex = resolveSettingsPanelIndex(descriptors, targetKey)
    if (panelIndex < 0) return -1
    return panelIndex + if (headerFoldedInList) 1 else 0
}

@Composable
internal fun SettingsSearchAndCategoryHeader(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    selectedCategory: SettingsPanelCategory?,
    onSelectCategory: (SettingsPanelCategory?) -> Unit,
    foldedInList: Boolean = false,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val horizontalPadding = if (foldedInList) 0.dp else densityTokens.screenPadding
    val topPadding = if (foldedInList) 0.dp else densityTokens.screenPadding
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding)
            .testTag("settings_search_and_category_header"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
        ) {
            ThemedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                accessibilityLabel = stringResource(R.string.settings_search_label),
                placeholder = {
                    Text(
                        text = stringResource(R.string.settings_search_placeholder),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = onClearSearch,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("settings_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(R.string.settings_search_clear_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_search_input"),
            )
        }
        SettingsCategoryPillBar(
            selectedCategory = selectedCategory,
            onSelectCategory = onSelectCategory,
            horizontalContentPadding = horizontalPadding,
        )
    }
}

@Composable
internal fun SettingsCategoryPillBar(
    selectedCategory: SettingsPanelCategory?,
    onSelectCategory: (SettingsPanelCategory?) -> Unit,
    horizontalContentPadding: Dp = LocalLinkpointLook.current.densityTokens.screenPadding,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .testTag("settings_category_pill_bar"),
        contentPadding = PaddingValues(horizontal = horizontalContentPadding),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = settingsCategoryPillTag(null)) {
            ThemedChip(
                selected = selectedCategory == null,
                onClick = { onSelectCategory(null) },
                label = {
                    Text(
                        text = stringResource(R.string.enum_controls_section_filter_all),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(settingsCategoryPillTag(null)),
            )
        }
        items(
            items = SettingsPanelCategory.entries,
            key = { settingsCategoryPillTag(it) },
        ) { category ->
            ThemedChip(
                selected = selectedCategory == category,
                onClick = { onSelectCategory(category) },
                label = {
                    Text(
                        text = stringResource(category.titleRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(settingsCategoryPillTag(category)),
            )
        }
    }
}

@Composable
internal fun SettingsSearchEmptyState(
    searchQuery: String,
    onReset: () -> Unit,
) {
    LinkpointStateBlock(
        kind = StateBlockKind.EMPTY,
        title = stringResource(R.string.settings_search_empty_title),
        message = stringResource(R.string.settings_search_empty_message, searchQuery.trim()),
        actionLabel = stringResource(R.string.settings_search_reset_action),
        onAction = onReset,
        scrollable = false,
        modifier = Modifier.testTag("settings_search_empty_state"),
    )
}

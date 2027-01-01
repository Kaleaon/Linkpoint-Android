package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.chat.EmojiCategory
import app.linkpoint.core.chat.EmojiDictionary
import app.linkpoint.core.chat.EmojiEntry
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveGrid
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveGridSection
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.feature.social.R as FeatureSocialR

private enum class EmojiPickerTab(
    val id: String,
    val labelRes: Int,
    val category: EmojiCategory?,
) {
    RECENT("recent", FeatureSocialR.string.social_chat_emoji_category_recent, null),
    SMILEYS("smileys", FeatureSocialR.string.social_chat_emoji_category_smileys, EmojiCategory.SMILEYS),
    GESTURES("gestures", FeatureSocialR.string.social_chat_emoji_category_gestures, EmojiCategory.GESTURES),
    HEARTS("hearts", FeatureSocialR.string.social_chat_emoji_category_hearts, EmojiCategory.HEARTS),
    ANIMALS("animals", FeatureSocialR.string.social_chat_emoji_category_animals, EmojiCategory.ANIMALS),
    OBJECTS("objects", FeatureSocialR.string.social_chat_emoji_category_objects, EmojiCategory.OBJECTS),
}

private val EMOJI_GRID_CELL_MIN_SIZE = 48.dp
private val EMOJI_PICKER_HEADER_RESERVE = 184.dp

/**
 * Compact, themed Emoji Picker bottom sheet with keyword search, category tabs, persisted Recent
 * emojis, and a 7-column emoji grid matching the approved Linkpoint Local Chat mockup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatEmojiPickerSheet(
    recentShortcodes: List<String>,
    onSelectEmoji: (EmojiEntry) -> Unit,
    onDismiss: () -> Unit,
    archetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.CONTENT_READER,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val performHaptic = rememberHapticPerformer()

    val recentEntries = remember(recentShortcodes) {
        EmojiDictionary.resolveRecentEntries(recentShortcodes)
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTab by rememberSaveable {
        mutableStateOf(
            if (recentEntries.isNotEmpty()) EmojiPickerTab.RECENT else EmojiPickerTab.SMILEYS,
        )
    }

    val searchResults = remember(searchQuery, recentShortcodes) {
        if (searchQuery.isBlank()) {
            emptyList()
        } else {
            EmojiDictionary.search(
                query = searchQuery,
                recentShortcodes = recentShortcodes,
                maxResults = 56,
            )
        }
    }

    val activeCategoryEntries = remember(selectedTab) {
        selectedTab.category?.let { EmojiDictionary.entriesForCategory(it) }
            ?: EmojiDictionary.entriesForCategory(EmojiCategory.SMILEYS)
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureSocialR.string.social_chat_emoji_picker_title),
        closeTestTag = "chat_emoji_picker_close",
        scrollableBody = false,
        compactBodyHeaderReserve = EMOJI_PICKER_HEADER_RESERVE * currentEffectiveFontScale().coerceAtLeast(1f),
        archetype = archetype,
        modifier = Modifier.testTag("chat_emoji_picker_sheet"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val isCompactHeight = rememberWindowHeightDp() < 480.dp
        val searchHeaderFocusController = rememberMovableFocusController(unifiedScroll)
        val searchAndTabsHeader: @Composable ColumnScope.() -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .movableFocusPreserving(searchHeaderFocusController),
                verticalArrangement = Arrangement.spacedBy(
                    if (isCompactHeight) density.microSpacing else density.listSpacing,
                ),
            ) {
                // Search input
                ThemedSearchTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                            tint = contentCs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("chat_emoji_picker_search_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(FeatureSocialR.string.social_chat_emoji_search_clear_cd),
                                    tint = contentCs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    placeholder = {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_chat_emoji_search_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    accessibilityLabel = stringResource(FeatureSocialR.string.social_chat_emoji_search_placeholder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_emoji_picker_search"),
                )

                // Category tabs (hidden while actively filtering by search query)
                if (searchQuery.isBlank()) {
                    ThemedSegmentedSelector(
                        options = EmojiPickerTab.entries.map { tab ->
                            ThemedSegmentedOption(
                                value = tab,
                                label = stringResource(tab.labelRes),
                                testTag = "chat_emoji_tab_${tab.id}",
                            )
                        },
                        selectedValue = selectedTab,
                        onSelect = { tab ->
                            performHaptic(HapticEffect.CHIP_TAP)
                            selectedTab = tab
                        },
                        role = Role.Tab,
                        fillMaxWidth = true,
                        scrollable = true,
                        compact = true,
                        containerTestTag = "chat_emoji_picker_tabs",
                        hapticEffect = null,
                    )
                }
            }
        }
        val gridSections: List<CompactChromeAdaptiveGridSection<EmojiEntry>> = when {
            searchQuery.isNotBlank() -> listOf(
                CompactChromeAdaptiveGridSection(
                    id = "search",
                    items = searchResults,
                    key = { "search_${it.shortcode}" },
                    emptyContent = {
                        ThemedInlineStatusBanner(
                            message = stringResource(FeatureSocialR.string.social_chat_emoji_no_results),
                            tone = StatusBadgeTone.NEUTRAL,
                            icon = LinkpointIcons.Status.Info,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier
                                .padding(vertical = density.screenPadding)
                                .testTag("chat_emoji_picker_empty"),
                        )
                    },
                ),
            )

            selectedTab == EmojiPickerTab.RECENT -> listOf(
                CompactChromeAdaptiveGridSection(
                    id = "recent",
                    items = recentEntries,
                    key = { "recent_${it.shortcode}" },
                    header = {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_chat_emoji_category_recent),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .padding(vertical = density.microSpacing)
                                .linkpointHeading()
                                .testTag("chat_emoji_recent_header"),
                        )
                    },
                    emptyContent = {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_chat_emoji_recent_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .padding(vertical = density.itemSpacing)
                                .testTag("chat_emoji_recent_empty"),
                        )
                    },
                ),
                CompactChromeAdaptiveGridSection(
                    id = "recent_all",
                    items = activeCategoryEntries,
                    key = { "recent_all_${it.shortcode}" },
                    header = {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_chat_emoji_category_smileys),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .padding(top = density.itemSpacing, bottom = density.microSpacing)
                                .linkpointHeading(),
                        )
                    },
                ),
            )

            else -> listOf(
                CompactChromeAdaptiveGridSection(
                    id = "category_${selectedTab.id}",
                    items = activeCategoryEntries,
                    key = { "cat_${it.shortcode}" },
                ),
            )
        }
        val emojiGrid: @Composable (Modifier) -> Unit = { gridModifier ->
            // guardrail-allow-unbounded-adaptive-grid: 48dp icon-only emoji cells intentionally stay in a dense multi-column grid
            CompactChromeAdaptiveGrid(
                sections = gridSections,
                minCellSize = EMOJI_GRID_CELL_MIN_SIZE,
                contentPadding = PaddingValues(bottom = density.listSpacing),
                horizontalSpacing = density.microSpacing,
                verticalSpacing = density.microSpacing,
                maxColumns = 8,
                collapseFontScale = null,
                modifier = gridModifier.testTag("chat_emoji_picker_grid"),
            ) { entry ->
                EmojiGridCell(
                    entry = entry,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onSelectEmoji(entry)
                    },
                )
            }
        }
        val latestSearchAndTabsHeader by rememberUpdatedState(searchAndTabsHeader)
        val movableSearchAndTabsHeader = remember {
            movableContentOf<ColumnScope> { scope ->
                with(scope) { latestSearchAndTabsHeader() }
            }
        }
        if (unifiedScroll) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = density.cardPadding,
                        vertical = if (isCompactHeight) 0.dp else density.compactSpacing,
                    ),
                verticalArrangement = Arrangement.spacedBy(
                    if (isCompactHeight) density.microSpacing else density.listSpacing,
                ),
            ) {
                movableSearchAndTabsHeader(this)
                emojiGrid(Modifier.fillMaxWidth())
            }
        } else {
            ViewportBoundedSheetBody(
                modifier = Modifier.padding(vertical = if (isCompactHeight) 0.dp else density.compactSpacing),
                horizontalPadding = density.cardPadding,
                verticalSpacing = if (isCompactHeight) density.microSpacing else density.listSpacing,
                header = { movableSearchAndTabsHeader(this) },
                body = { _ ->
                    emojiGrid(
                        Modifier
                            .fillMaxWidth()
                            .adaptiveSheetListHeight(
                                columnScope = this,
                                phoneMaxHeight = 280.dp,
                                phoneMinHeight = Dp.Unspecified,
                                useWeightOnBottomSheet = true,
                            ),
                    )
                },
            )
        }
    }
}

@Composable
private fun EmojiGridCell(
    entry: EmojiEntry,
    onClick: () -> Unit,
) {
    val cellDescription = stringResource(
        FeatureSocialR.string.social_chat_emoji_chip_cd,
        entry.glyph,
        entry.formattedShortcode,
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(LocalLinkpointLook.current.tileShape)
            .themedAudioClickable(shape = LocalLinkpointLook.current.tileShape, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = cellDescription
            }
            .testTag("chat_emoji_cell_${entry.shortcode}"),
    ) {
        Text(
            text = entry.glyph,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

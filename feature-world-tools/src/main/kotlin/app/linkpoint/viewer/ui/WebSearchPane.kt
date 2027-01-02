package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveInputActionRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
private fun WebSearchCategory.labelRes(): Int = when (this) {
    WebSearchCategory.ALL -> FeatureWorldToolsR.string.grid_search_web_category_all
    WebSearchCategory.PLACES -> UiComponentsR.string.commerce_grid_search_section_places
    WebSearchCategory.EVENTS -> UiComponentsR.string.commerce_grid_search_section_events
    WebSearchCategory.GROUPS -> UiComponentsR.string.commerce_grid_search_section_groups
    WebSearchCategory.PEOPLE -> UiComponentsR.string.commerce_grid_search_section_people
    WebSearchCategory.LAND -> FeatureWorldToolsR.string.grid_search_web_category_land
    WebSearchCategory.CLASSIFIEDS -> UiComponentsR.string.commerce_grid_search_section_classifieds
}

/**
 * Embedded Web Search pane inside [GridSearchScreen].
 *
 * Renders a compact native Compose search header (query input, category filter chips, and
 * account-clamped maturity toggles) above [DestinationsGuidePane]'s Back/Reload toolbar and
 * security-hardened [SlurlWebView].
 */
@Composable
fun ColumnScope.WebSearchPane(
    host: ViewerHost,
    activeGrid: Grid,
    searchBaseUrl: String,
    accountMaturity: MaturityRating?,
    onSlurlSelected: (SlurlDestination) -> Unit,
    modifier: Modifier = Modifier,
    controller: SlurlWebViewController = rememberSlurlWebViewController(),
) {
    val moderateAllowed = accountMaturity?.allows(MaturityRating.MODERATE) ?: true
    val adultAllowed = accountMaturity?.allows(MaturityRating.ADULT) ?: true

    var queryText by rememberSaveable(activeGrid.key) { mutableStateOf("") }
    var submittedQuery by rememberSaveable(activeGrid.key) { mutableStateOf("") }
    var selectedCategory by rememberSaveable(activeGrid.key) { mutableStateOf(WebSearchCategory.ALL) }
    var includeGeneral by rememberSaveable(activeGrid.key) { mutableStateOf(true) }
    var includeModerate by rememberSaveable(activeGrid.key) { mutableStateOf(moderateAllowed) }
    var includeAdult by rememberSaveable(activeGrid.key) { mutableStateOf(false) }
    var submitNonce by remember(activeGrid.key) { mutableIntStateOf(0) }

    LaunchedEffect(moderateAllowed, adultAllowed) {
        if (!moderateAllowed && includeModerate) {
            includeModerate = false
        }
        if (!adultAllowed && includeAdult) {
            includeAdult = false
        }
        if (!includeGeneral && !(includeModerate && moderateAllowed) && !(includeAdult && adultAllowed)) {
            includeGeneral = true
        }
    }

    val effectiveUrl = remember(
        searchBaseUrl,
        submittedQuery,
        selectedCategory,
        includeGeneral,
        includeModerate,
        includeAdult,
        accountMaturity,
    ) {
        PlacesUiLogic.buildWebSearchUrl(
            baseUrl = searchBaseUrl,
            query = submittedQuery,
            category = selectedCategory,
            includeGeneral = includeGeneral,
            includeModerate = includeModerate,
            includeAdult = includeAdult,
            accountMaturity = accountMaturity,
        )
    }

    fun submitQuery() {
        submittedQuery = queryText.trim()
        submitNonce += 1
    }

    DestinationsGuidePane(
        host = host,
        activeGrid = activeGrid,
        destinationsUrl = effectiveUrl,
        reloadKey = "grid-search-web-${activeGrid.key}-$submitNonce",
        controller = controller,
        onSlurlSelected = onSlurlSelected,
        paneTestTag = "grid_search_web_pane",
        backButtonTestTag = "grid_search_web_back",
        reloadButtonTestTag = "grid_search_web_reload",
        webViewTestTag = "grid_search_web_webview",
        reloadContentDescription = stringResource(FeatureWorldToolsR.string.grid_search_web_reload_cd),
        webViewContentDescription = stringResource(
            FeatureWorldToolsR.string.grid_search_web_webview_cd,
            activeGrid.label,
        ),
        headerContent = {
            WebSearchControlsHeader(
                host = host,
                gridLabel = activeGrid.label,
                queryText = queryText,
                onQueryChange = { queryText = it },
                onClearQuery = {
                    queryText = ""
                    if (submittedQuery.isNotEmpty()) {
                        submittedQuery = ""
                        submitNonce += 1
                    }
                },
                onSubmit = ::submitQuery,
                selectedCategory = selectedCategory,
                onCategorySelected = { category ->
                    selectedCategory = category
                    submitQuery()
                },
                includeGeneral = includeGeneral,
                includeModerate = includeModerate && moderateAllowed,
                includeAdult = includeAdult && adultAllowed,
                moderateAllowed = moderateAllowed,
                adultAllowed = adultAllowed,
                onToggleGeneral = {
                    val nextGeneral = !includeGeneral
                    val effMod = includeModerate && moderateAllowed
                    val effAdult = includeAdult && adultAllowed
                    includeGeneral = if (!nextGeneral && !effMod && !effAdult) true else nextGeneral
                    submitQuery()
                },
                onToggleModerate = {
                    if (moderateAllowed) {
                        val nextMod = !includeModerate
                        includeModerate = nextMod
                        if (!includeGeneral && !nextMod && !(includeAdult && adultAllowed)) {
                            includeGeneral = true
                        }
                        submitQuery()
                    }
                },
                onToggleAdult = {
                    if (adultAllowed) {
                        val nextAdult = !includeAdult
                        includeAdult = nextAdult
                        if (!includeGeneral && !(includeModerate && moderateAllowed) && !nextAdult) {
                            includeGeneral = true
                        }
                        submitQuery()
                    }
                },
            )
        },
        modifier = modifier,
    )
}

@Composable
private fun WebSearchControlsHeader(
    host: ViewerHost,
    gridLabel: String,
    queryText: String,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSubmit: () -> Unit,
    selectedCategory: WebSearchCategory,
    onCategorySelected: (WebSearchCategory) -> Unit,
    includeGeneral: Boolean,
    includeModerate: Boolean,
    includeAdult: Boolean,
    moderateAllowed: Boolean,
    adultAllowed: Boolean,
    onToggleGeneral: () -> Unit,
    onToggleModerate: () -> Unit,
    onToggleAdult: () -> Unit,
) {
    val compactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("grid_search_web_header"),
        verticalArrangement = Arrangement.spacedBy(compactSpacing),
    ) {
        AdaptiveInputActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = listSpacing,
            rowVerticalAlignment = Alignment.CenterVertically,
            input = { fieldModifier ->
                ThemedTextField(
                    value = queryText,
                    onValueChange = onQueryChange,
                    placeholder = {
                        Text(
                            text = stringResource(
                                FeatureWorldToolsR.string.grid_search_web_input_placeholder,
                                gridLabel,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    trailingIcon = if (queryText.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = onClearQuery,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("grid_search_web_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(UiComponentsR.string.commerce_grid_search_clear),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    modifier = fieldModifier
                        .worldTextInputFocus(host.worldInput)
                        .testTag("grid_search_web_input"),
                )
            },
            action = { buttonModifier ->
                ThemedButton(
                    onClick = onSubmit,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_web_submit"),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.commerce_grid_search_find),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
        )

        WebSearchFilterChipsRow(
            selectedCategory = selectedCategory,
            onCategorySelected = onCategorySelected,
            includeGeneral = includeGeneral,
            includeModerate = includeModerate,
            includeAdult = includeAdult,
            moderateAllowed = moderateAllowed,
            adultAllowed = adultAllowed,
            onToggleGeneral = onToggleGeneral,
            onToggleModerate = onToggleModerate,
            onToggleAdult = onToggleAdult,
        )
    }
}

@Composable
private fun WebSearchFilterChipsRow(
    selectedCategory: WebSearchCategory,
    onCategorySelected: (WebSearchCategory) -> Unit,
    includeGeneral: Boolean,
    includeModerate: Boolean,
    includeAdult: Boolean,
    moderateAllowed: Boolean,
    adultAllowed: Boolean,
    onToggleGeneral: () -> Unit,
    onToggleModerate: () -> Unit,
    onToggleAdult: () -> Unit,
) {
    val compactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("grid_search_web_filter_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(compactSpacing),
    ) {
        Row(
            modifier = Modifier.selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(compactSpacing),
        ) {
            for (category in WebSearchCategory.entries) {
                ThemedChip(
                    label = stringResource(category.labelRes()),
                    selected = selectedCategory == category,
                    role = Role.RadioButton,
                    onClick = { onCategorySelected(category) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_web_category_${category.secondLifeCollection}"),
                )
            }
        }
        ThemedVerticalDivider(
            style = ThemedDividerStyle.SUBTLE,
            modifier = Modifier.height(20.dp),
        )
        ThemedChip(
            label = viewerStringResource("commerce_grid_search_maturity_g_short", "G"),
            checked = includeGeneral,
            accessibilityLabel = viewerStringResource("commerce_grid_search_maturity_general", "General (G)"),
            onClick = onToggleGeneral,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("grid_search_web_maturity_g"),
        )
        ThemedChip(
            label = viewerStringResource("commerce_grid_search_maturity_m_short", "M"),
            checked = includeModerate,
            enabled = moderateAllowed,
            accessibilityLabel = stringResource(FeatureWorldToolsR.string.commerce_grid_search_maturity_moderate),
            onClick = onToggleModerate,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("grid_search_web_maturity_m"),
        )
        ThemedChip(
            label = viewerStringResource("commerce_grid_search_maturity_a_short", "A"),
            checked = includeAdult,
            enabled = adultAllowed,
            accessibilityLabel = stringResource(FeatureWorldToolsR.string.commerce_grid_search_maturity_adult),
            onClick = onToggleAdult,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("grid_search_web_maturity_a"),
        )
    }
}

@Composable
fun ColumnScope.WebSearchEmptyState(
    gridLabel: String,
    shellOverlayBottomPadding: Dp,
    onSwitchToPlaces: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .compactChromeAdaptiveVerticalScroll(columnScope = this, fill = true)
            .padding(
                top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                bottom = LocalLinkpointDensity.current.menuItemVerticalPadding + shellOverlayBottomPadding,
            )
            .testTag("grid_search_web_empty_state"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = stringResource(FeatureWorldToolsR.string.grid_search_web_empty_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.linkpointHeading(),
        )
        Text(
            text = stringResource(FeatureWorldToolsR.string.grid_search_web_empty_body, gridLabel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedButton(
            onClick = onSwitchToPlaces,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("grid_search_web_switch_places"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(
                text = stringResource(
                    UiComponentsR.string.commerce_grid_search_search,
                    stringResource(UiComponentsR.string.commerce_grid_search_section_places),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

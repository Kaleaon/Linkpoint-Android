package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.EnvironmentSettingsKind
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

enum class MyEnvironmentsFilter {
    ALL,
    SKY,
    WATER,
    DAY_CYCLE,
}

/**
 * Reusable bottom sheet for browsing, searching, filtering, and applying inventory EEP Settings
 * assets (`AssetType = 56`, including `AT_LINK` items) from Phototools, Quick Prefs, and the EEP
 * Editor without leaving the 3D viewport.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyEnvironmentsPickerSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onSelectItem: (suspend (InventoryItem) -> Unit)? = null,
    showUseSharedButton: Boolean = true,
    filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var loadingItemId by remember { mutableStateOf<java.util.UUID?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = stringResource(FeatureWorldToolsR.string.my_environments_title),
        modifier = Modifier.testTag("my_environments_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val hostUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val localCompactScroll = !hostUnifiedScroll && rememberImeVisible()
        val unifiedScroll = hostUnifiedScroll || localCompactScroll
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (localCompactScroll) {
                        Modifier.verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.my_environments_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(FeatureWorldToolsR.string.my_environments_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }

            if (envLockedByRlva) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_phototools_sky_env_locked_rlva", "Sky & environment edits locked by RLVa (@setenv=n)")),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.tertiary,
                    modifier = Modifier.testTag("my_environments_rlva_locked"),
                )
            }

            RlvaInventoryGate(
                host = host,
                title = stringResource(FeatureWorldToolsR.string.my_environments_title),
                lockedTestTag = "my_environments_inventory_rlva_locked",
                embeddedInSheet = true,
            ) {
                MyEnvironmentsInventorySection(
                    host = host,
                    envLockedByRlva = envLockedByRlva,
                    unifiedScroll = unifiedScroll,
                    loadingItemId = loadingItemId,
                    onLoadingItemIdChange = { loadingItemId = it },
                    errorText = errorText,
                    onErrorTextChange = { errorText = it },
                    onSelectItem = onSelectItem,
                    filterDispatcher = filterDispatcher,
                )
            }

            if (showUseSharedButton) {
                ThemedButton(
                    onClick = {
                        if (envLockedByRlva) return@ThemedButton
                        errorText = null
                        host.auroraWeather.useSharedEnvironment()
                    },
                    enabled = !envLockedByRlva && loadingItemId == null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("my_environments_use_shared"),
                ) {
                    Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(ViewerResourceBridge.stringResByName("my_environments_use_shared", "Use Shared Environment")))
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.MyEnvironmentsInventorySection(
    host: ViewerHost,
    envLockedByRlva: Boolean,
    unifiedScroll: Boolean,
    loadingItemId: java.util.UUID?,
    onLoadingItemIdChange: (java.util.UUID?) -> Unit,
    errorText: String?,
    onErrorTextChange: (String?) -> Unit,
    onSelectItem: (suspend (InventoryItem) -> Unit)?,
    filterDispatcher: CoroutineDispatcher,
) {
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val skyState by host.phototoolsSkyState.collectAsStateWithLifecycle()
    val fixedSkyAssetId by host.session.fixedSkyAssetId.collectAsStateWithLifecycle()
    val cacheRevision by host.session.settingsAssets.completionRevision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme

    var query by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(MyEnvironmentsFilter.ALL) }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    var allSettingsItems by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasLoadedSettings by remember { mutableStateOf(false) }
    var lastAsyncQuery by remember { mutableStateOf(query) }
    val filterGeneration = remember { AtomicInteger(0) }
    LaunchedEffect(inv, query, activeLocaleTags, defaultLocale, filterDispatcher) {
        // Claim the generation up front so an older in-flight filter can
        // never publish after this effect has started.
        val generation = filterGeneration.incrementAndGet()
        val queryChanged = query != lastAsyncQuery
        lastAsyncQuery = query
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = crawlProgress.isCrawling,
            hasPreviousResult = hasLoadedSettings,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        // Run the filter to completion even if this effect is restarted by
        // a fresh inventory emission while it is in flight: cancelling and
        // re-queueing on every emission can starve the first result
        // indefinitely under a busy inventory crawl (the same starvation
        // WardrobeLayerPickerSheet already guards against). The generation
        // guard keeps a superseded result from overwriting a newer one.
        val filtered = withContext(NonCancellable) {
            InventoryActionLogic.collectSettingsItemsOffMainThread(
                state = inv,
                query = query,
                dispatcher = filterDispatcher,
                locale = defaultLocale,
            )
        }
        if (filterGeneration.get() == generation) {
            allSettingsItems = filtered
            hasLoadedSettings = true
        }
    }
    val visibleItems = remember(allSettingsItems, activeFilter, inv, cacheRevision) {
        allSettingsItems.filter { item ->
            val resolved = inv.resolveItem(item)
            val cached = resolved.assetId?.let { host.session.settingsAssets.peek(it) }
            val kind = InventoryActionLogic.inferSettingsKind(resolved, cached)
            when (activeFilter) {
                MyEnvironmentsFilter.ALL -> true
                MyEnvironmentsFilter.SKY -> kind == EnvironmentSettingsKind.SKY
                MyEnvironmentsFilter.WATER -> kind == EnvironmentSettingsKind.WATER
                MyEnvironmentsFilter.DAY_CYCLE -> kind == EnvironmentSettingsKind.DAY_CYCLE
            }
        }
    }

    ThemedSearchTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text(stringResource(FeatureWorldToolsR.string.my_environments_search_label)) },
        leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("my_environments_search"),
    )

    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup(),
        horizontalSpacing = 6.dp,
    ) {
        val filterChips = listOf(
            MyEnvironmentsFilter.ALL to FeatureWorldToolsR.string.my_environments_filter_all,
            MyEnvironmentsFilter.SKY to FeatureWorldToolsR.string.my_environments_filter_sky,
            MyEnvironmentsFilter.WATER to FeatureWorldToolsR.string.my_environments_filter_water,
            MyEnvironmentsFilter.DAY_CYCLE to FeatureWorldToolsR.string.my_environments_filter_day_cycle,
        )
        for ((filter, labelRes) in filterChips) {
            val selected = activeFilter == filter
            ThemedChip(
                selected = selected,
                onClick = { activeFilter = filter },
                label = { Text(stringResource(labelRes)) },
                leadingIcon = if (selected && filter != MyEnvironmentsFilter.ALL) {
                    { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                } else {
                    null
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("my_environments_filter_${filter.name.lowercase()}"),
            )
        }
    }

    if (loadingItemId != null) {
        LinkpointLoadingState(
            label = stringResource(FeatureWorldToolsR.string.my_environments_loading),
            layout = LinkpointLoadingLayout.Inline,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("my_environments_loading"),
        )
    }

    errorText?.let { err ->
        ThemedInlineStatusBanner(
            message = err,
            tone = StatusBadgeTone.ERROR,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Assertive,
            modifier = Modifier.testTag("my_environments_error"),
        )
    }

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

    if (visibleItems.isEmpty()) {
        val isFiltered = query.isNotBlank() || activeFilter != MyEnvironmentsFilter.ALL
        LinkpointStateBlock(
            kind = StateBlockKind.EMPTY,
            surface = StateBlockSurface.CARD,
            icon = if (isFiltered) {
                LinkpointIcons.Status.NoResults
            } else {
                LinkpointIcons.World.EnvironmentSun
            },
            title = stringResource(
                if (isFiltered) {
                    FeatureWorldToolsR.string.my_environments_empty_filtered_title
                } else {
                    FeatureWorldToolsR.string.my_environments_empty_title
                },
            ),
            message = stringResource(
                if (isFiltered) {
                    FeatureWorldToolsR.string.my_environments_empty_filtered
                } else {
                    FeatureWorldToolsR.string.my_environments_empty
                },
            ),
            actionLabel = if (isFiltered) {
                stringResource(ViewerResourceBridge.stringResByName("world_places_clear_filter", "Clear filter"))
            } else {
                null
            },
            onAction = if (isFiltered) {
                {
                    query = ""
                    activeFilter = MyEnvironmentsFilter.ALL
                }
            } else {
                null
            },
            // Bounded (non-unified) hosts: weight lets the empty
            // block shrink/scroll instead of squeezing the Use
            // Shared button below to zero height on compact or
            // large-font viewports. Unified hosts already scroll
            // as one column, where weight would be unbounded.
            scrollable = !unifiedScroll,
            primaryActionTestTag = "my_environments_clear_filter",
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (!unifiedScroll) {
                        Modifier.weight(1f, fill = false)
                    } else {
                        Modifier
                    },
                )
                .testTag("my_environments_empty"),
        )
    } else {
        val renderEnvironmentItem: @Composable (InventoryItem) -> Unit = { item ->
            val resolved = inv.resolveItem(item)
            val cached = resolved.assetId?.let { host.session.settingsAssets.peek(it) }
            val kind = InventoryActionLogic.inferSettingsKind(resolved, cached)
            val isActive = resolved.assetId != null &&
                (skyState.activeAssetId == resolved.assetId || fixedSkyAssetId == resolved.assetId)
            val kindIcon = when (kind) {
                EnvironmentSettingsKind.SKY -> LinkpointIcons.World.EnvironmentSun
                EnvironmentSettingsKind.WATER -> LinkpointIcons.World.Water
                EnvironmentSettingsKind.DAY_CYCLE -> LinkpointIcons.Status.PresenceAway
            }
            val kindLabel = when (kind) {
                EnvironmentSettingsKind.SKY -> stringResource(FeatureWorldToolsR.string.my_environments_filter_sky)
                EnvironmentSettingsKind.WATER -> stringResource(FeatureWorldToolsR.string.my_environments_filter_water)
                EnvironmentSettingsKind.DAY_CYCLE -> stringResource(FeatureWorldToolsR.string.my_environments_filter_day_cycle)
            }
            val breadcrumb = inv.folderBreadcrumb(item.parentId)
            val missingAssetIdMsg = stringResource(FeatureWorldToolsR.string.my_environments_missing_asset_id)
            val loadFailedMsg = stringResource(FeatureWorldToolsR.string.my_environments_error_load_failed)

            SafeListItem(
                headlineContent = {
                    Text(
                        text = item.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isActive) cs.primary else cs.onSurface,
                    )
                },
                supportingContent = {
                    Text(
                        text = "$kindLabel · $breadcrumb",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = cs.onSurfaceVariant,
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = kindIcon,
                        contentDescription = null,
                        tint = if (isActive) cs.primary else cs.onSurfaceVariant,
                    )
                },
                trailingContent = if (isActive) {
                    {
                        ThemedSurface(
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                        ) {
                            val contentCs = MaterialTheme.colorScheme
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("my_environments_active_badge", "Active")),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.primary,
                                )
                            }
                        }
                    }
                } else {
                    null
                },
                containerColor = if (isActive) {
                    cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.14f)
                } else {
                    Color.Transparent
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(!envLockedByRlva && loadingItemId == null)
                    .testTag("my_environments_item_${item.id}"),
                enabled = !envLockedByRlva && loadingItemId == null,
                role = Role.Button,
                onClick = {
                    if (envLockedByRlva) return@SafeListItem
                    if (resolved.assetId == null) {
                        onErrorTextChange(missingAssetIdMsg)
                        return@SafeListItem
                    }
                    onErrorTextChange(null)
                    onLoadingItemIdChange(item.id)
                    scope.launch {
                        try {
                            if (onSelectItem != null) {
                                onSelectItem(resolved)
                            } else {
                                val _ = host.auroraWeather.applyInventorySettingsLocally(item)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            onErrorTextChange(e.message ?: loadFailedMsg)
                        } finally {
                            onLoadingItemIdChange(null)
                        }
                    }
                },
            )
        }

        if (unifiedScroll) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("my_environments_list"),
            ) {
                for (item in visibleItems) {
                    key(item.id.toString()) {
                        renderEnvironmentItem(item)
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .testTag("my_environments_list"),
            ) {
                items(visibleItems, key = { it.id.toString() }) { item ->
                    renderEnvironmentItem(item)
                }
            }
        }
    }
}

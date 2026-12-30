package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewportBoundedHeightIn
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Filterable modal sheet allowing the resident to browse inventory wearables, BoM layers, and
 * mesh attachments and either stack them cleanly (`wearLayer`) or replace the active slot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WardrobeLayerPickerSheet(
    host: ViewerHost,
    initialSlot: WearableType?,
    initialCategory: LayerManagerCategory,
    wornWearableIds: Set<UUID>,
    attachedIds: Set<UUID>,
    onWearItem: (InventoryItem, Boolean) -> Unit,
    onDismiss: () -> Unit,
    wearEnabled: Boolean = true,
    filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onFetchFolders: suspend (List<UUID>) -> Unit = { folderIds -> host.session.fetchInventoryFolders(folderIds) },
) {
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedSlot by remember(initialSlot) { mutableStateOf(initialSlot) }
    var selectedCategory by remember(initialSlot, initialCategory) {
        mutableStateOf(
            if (initialSlot != null) LayerManagerCategory.ALL else initialCategory,
        )
    }
    var searchQuery by remember { mutableStateOf("") }
    var fetchingFolders by remember { mutableStateOf(false) }
    var fetchMessage by remember { mutableStateOf<String?>(null) }

    val unloadedFolders = remember(inv) {
        BomLayerManagerLogic.unloadedWardrobeFolderIds(inv)
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val unnamedItemLabel = stringResource(R.string.bom_wardrobe_unnamed_item)
    var candidates by remember { mutableStateOf<List<InventoryWardrobeCandidate>>(emptyList()) }
    var hasLoadedCandidates by remember { mutableStateOf(false) }
    var lastAsyncQuery by remember { mutableStateOf(searchQuery) }
    val filterGeneration = remember { AtomicInteger(0) }
    LaunchedEffect(
        inv,
        wornWearableIds,
        attachedIds,
        selectedSlot,
        selectedCategory,
        searchQuery,
        activeLocaleTags,
        defaultLocale,
        unnamedItemLabel,
        filterDispatcher,
    ) {
        // Claim the generation up front so an older in-flight filter can
        // never publish after this effect has started.
        val generation = filterGeneration.incrementAndGet()
        val queryChanged = searchQuery != lastAsyncQuery
        lastAsyncQuery = searchQuery
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = crawlProgress.isCrawling,
            hasPreviousResult = hasLoadedCandidates,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        // Run the filter to completion even if this effect is restarted by
        // a fresh inventory/worn-state emission while it is in flight:
        // cancelling and re-queueing on every emission can starve the
        // first result indefinitely under a busy inventory crawl. The
        // generation guard keeps a superseded result from overwriting a
        // newer one.
        val filtered = withContext(NonCancellable) {
            BomLayerManagerLogic.collectWardrobeCandidatesOffMainThread(
                inv = inv,
                wornWearableIds = wornWearableIds,
                attachedIds = attachedIds,
                filterSlot = selectedSlot,
                category = selectedCategory,
                query = searchQuery,
                dispatcher = filterDispatcher,
                locale = defaultLocale,
                slotLabelResolver = { slot -> context.getString(slot.labelRes()) },
                unnamedItemLabel = unnamedItemLabel,
            )
        }
        if (filterGeneration.get() == generation) {
            candidates = filtered
            hasLoadedCandidates = true
        }
    }

    // Read candidates in the outer composition scope so this composable subscribes
    // before LaunchedEffect runs; otherwise ModalBottomSheet's initial subcomposition
    // can miss an async update that finishes before the dialog window first composes.
    val currentCandidates = candidates

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = stringResource(R.string.bom_wardrobe_picker_pane_title),
        modifier = Modifier.testTag("bom_wardrobe_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
        val parentUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val availableMaxHeight = maxHeight
            val useUnifiedScroll =
                parentUnifiedScroll || (constraints.hasBoundedHeight && availableMaxHeight < COMPACT_HEIGHT_MIN_DP.dp)
            val containerModifier = if (useUnifiedScroll && !parentUnifiedScroll) {
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxWidth()
            }
            Column(
                modifier = containerModifier
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedSlot?.let { slot ->
                                stringResource(R.string.bom_wardrobe_picker_add_slot, stringResource(slot.labelRes()))
                            } ?: stringResource(R.string.bom_wardrobe_picker_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.bom_wardrobe_compatible_items,
                                currentCandidates.size,
                                currentCandidates.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                    ThemedIconButton(
                        onClick = {
                            emitModalCloseAudio?.invoke()
                            onDismiss()
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("bom_wardrobe_close"),
                        playInteractionSound = false,
                    ) {
                        Icon(LinkpointIcons.Action.Close, contentDescription = stringResource(R.string.bom_wardrobe_picker_close_cd))
                    }
                }

                ThemedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text(stringResource(R.string.bom_wardrobe_search_label)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            ThemedIconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(LinkpointIcons.Action.Close, contentDescription = stringResource(R.string.bom_wardrobe_clear_search_cd))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("bom_wardrobe_search"),
                )

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    item(key = "slot_all") {
                        ThemedChip(
                            label = stringResource(R.string.bom_wardrobe_all_slots),
                            selected = selectedSlot == null && selectedCategory == LayerManagerCategory.ALL,
                            onClick = {
                                selectedSlot = null
                                selectedCategory = LayerManagerCategory.ALL
                            },
                            modifier = Modifier.testTag("bom_wardrobe_slot_all"),
                        )
                    }
                    items(BomLayerManagerLogic.displaySlotOrder(), key = { "slot_${it.name}" }) { slot ->
                        ThemedChip(
                            label = stringResource(slot.labelRes()),
                            selected = selectedSlot == slot,
                            onClick = {
                                if (selectedSlot == slot) {
                                    selectedSlot = null
                                    selectedCategory = LayerManagerCategory.ALL
                                } else {
                                    selectedSlot = slot
                                }
                            },
                            modifier = Modifier.testTag("bom_wardrobe_slot_${slot.rlvaName}"),
                        )
                    }
                }

                if (unloadedFolders.isNotEmpty()) {
                    ThemedSurface(
                        shape = LocalLinkpointLook.current.tileShape,
                        containerColor = contentCs.themedSubtleContainerTint(ContainerTone.SECONDARY),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, tint = contentCs.secondary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.bom_wardrobe_unloaded_folders,
                                        unloadedFolders.size,
                                        unloadedFolders.size,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = stringResource(R.string.bom_wardrobe_unloaded_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                            if (fetchingFolders) {
                                CrystalLoader(modifier = Modifier.size(20.dp), variant = CrystalLoaderVariant.Inline)
                            } else {
                                ThemedButton(
                                    variant = ThemedButtonVariant.OUTLINED,
                                    onClick = {
                                        scope.launch {
                                            fetchingFolders = true
                                            fetchMessage = null
                                            try {
                                                val err = executeInventoryFolderFetch(
                                                    context.getString(R.string.bom_wardrobe_error_load_folder),
                                                ) {
                                                    onFetchFolders(unloadedFolders)
                                                }
                                                fetchMessage = err ?: context.getString(R.string.bom_wardrobe_status_synced_folders)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } finally {
                                                fetchingFolders = false
                                            }
                                        }
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("bom_fetch_wardrobe_folders"),
                                ) {
                                    Text(stringResource(R.string.bom_wardrobe_fetch_button))
                                }
                            }
                        }
                    }
                }

                fetchMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                }

                if (currentCandidates.isEmpty()) {
                    ThemedSurface(
                        shape = LocalLinkpointLook.current.tileShape,
                        containerColor = contentCs.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    ) {
                        Text(
                            text = stringResource(
                                if (unloadedFolders.isNotEmpty()) {
                                    R.string.bom_wardrobe_empty_unloaded
                                } else {
                                    R.string.bom_wardrobe_empty
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                        )
                    }
                } else if (useUnifiedScroll) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        currentCandidates.forEach { candidate ->
                            val attachBlockReason = remember(
                                candidate.item,
                                candidate.isAttachableObject,
                                candidate.isAlreadyWorn,
                                rlvaEnabled,
                                rlvaRestrictions,
                                attachedIds,
                                selfAttachmentRevision,
                                activeLocaleTags,
                            ) {
                                if (candidate.isAttachableObject && !candidate.isAlreadyWorn) {
                                    host.session.queryRlvaAttachInventoryItemBlockReason(
                                        item = candidate.item,
                                        attachmentPt = 0,
                                        add = true,
                                    )?.formatLocalized(context)
                                } else {
                                    null
                                }
                            }
                            WardrobeCandidateRow(
                                candidate = candidate,
                                actionsEnabled = wearEnabled,
                                attachBlockReason = attachBlockReason,
                                onAddLayer = { onWearItem(candidate.item, false) },
                                onReplaceSlot = { onWearItem(candidate.item, true) },
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .viewportBoundedHeightIn(
                                availableMaxHeight = availableMaxHeight,
                                maxHeight = 360.dp,
                            ),
                        contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        items(currentCandidates, key = { "pick_${it.item.id}" }) { candidate ->
                            val attachBlockReason = remember(
                                candidate.item,
                                candidate.isAttachableObject,
                                candidate.isAlreadyWorn,
                                rlvaEnabled,
                                rlvaRestrictions,
                                attachedIds,
                                selfAttachmentRevision,
                                activeLocaleTags,
                            ) {
                                if (candidate.isAttachableObject && !candidate.isAlreadyWorn) {
                                    host.session.queryRlvaAttachInventoryItemBlockReason(
                                        item = candidate.item,
                                        attachmentPt = 0,
                                        add = true,
                                    )?.formatLocalized(context)
                                } else {
                                    null
                                }
                            }
                            WardrobeCandidateRow(
                                candidate = candidate,
                                actionsEnabled = wearEnabled,
                                attachBlockReason = attachBlockReason,
                                onAddLayer = { onWearItem(candidate.item, false) },
                                onReplaceSlot = { onWearItem(candidate.item, true) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WardrobeCandidateRow(
    candidate: InventoryWardrobeCandidate,
    onAddLayer: () -> Unit,
    onReplaceSlot: () -> Unit,
    actionsEnabled: Boolean = true,
    attachBlockReason: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val canStack = candidate.wearableType?.allowsMultipleLayers == true
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = if (candidate.isAlreadyWorn) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow,
        borderColor = if (candidate.isAlreadyWorn) cs.primary else null,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = candidate.resolvedName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${stringResource(candidate.typeBadgeLabelRes)} · ${candidate.folderBreadcrumb}",
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (attachBlockReason != null) {
                        Text(
                            text = attachBlockReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.error,
                            modifier = Modifier.testTag("bom_pick_lock_reason_${candidate.item.id}"),
                        )
                    }
                }
                if (candidate.isAlreadyWorn) {
                    ThemedSurface(
                        shape = LocalLinkpointLook.current.badgeShape,
                        containerColor = contentCs.primaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(12.dp), tint = contentCs.onPrimaryContainer)
                            Text(
                                stringResource(R.string.bom_wardrobe_badge_worn),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (canStack) {
                    ThemedButton(
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = actionsEnabled,
                        onClick = onReplaceSlot,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("bom_pick_replace_${candidate.item.id}"),
                    ) {
                        Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = stringResource(R.string.bom_wardrobe_replace_slot),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = onAddLayer,
                        enabled = actionsEnabled && !candidate.isAlreadyWorn,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("bom_pick_add_${candidate.item.id}"),
                    ) {
                        Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = stringResource(
                                if (candidate.isAlreadyWorn) R.string.bom_wardrobe_layer_worn else R.string.bom_layer_add_layer,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    ThemedButton(
                        onClick = if (candidate.isAttachableObject) onAddLayer else onReplaceSlot,
                        enabled = actionsEnabled && !candidate.isAlreadyWorn && attachBlockReason == null,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("bom_pick_wear_${candidate.item.id}"),
                    ) {
                        Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            stringResource(
                                when {
                                    candidate.isAlreadyWorn -> R.string.bom_wardrobe_status_active
                                    candidate.isAttachableObject -> R.string.bom_layer_attach_mesh
                                    else -> R.string.bom_wardrobe_action_wear
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
}

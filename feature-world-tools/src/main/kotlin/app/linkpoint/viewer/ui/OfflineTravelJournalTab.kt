package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.data.VirtualTour
import app.linkpoint.viewer.data.VirtualTourScene
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedBorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

enum class OfflineTravelJournalSection {
    SNAPSHOTS,
    FIELD_NOTES,
}

@Composable
fun OfflineTravelJournalTab(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
    launchShareIntent: ((Intent) -> Unit)? = null,
    initialSection: OfflineTravelJournalSection = OfflineTravelJournalSection.SNAPSHOTS,
    hubHeaderContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val slurlCopiedMsg = stringResource(ViewerResourceBridge.stringResByName("offline_hub_landmarks_slurl_copied"))
    val pinSlurlCopiedMsg = stringResource(ViewerResourceBridge.stringResByName("spatial_pin_slurl_copied"))
    val packSlurlCopiedMsg = stringResource(ViewerResourceBridge.stringResByName("spatial_pin_pack_copied"))
    val shareUnavailableMsg = stringResource(FeatureWorldToolsR.string.spatial_pin_share_unavailable)
    val slurlClipLabel = stringResource(ViewerResourceBridge.stringResByName("offline_hub_journal_slurl_label"))
    val shareChooserTitle = stringResource(FeatureWorldToolsR.string.offline_hub_journal_share_slurl)

    var selectedSection by rememberSaveable(account.canonicalScope) { mutableStateOf(initialSection) }
    var searchQuery by rememberSaveable(account.canonicalScope) { mutableStateOf("") }
    var statusMessage by remember(account.canonicalScope) { mutableStateOf<String?>(null) }
    var statusIsError by remember(account.canonicalScope) { mutableStateOf(false) }
    var pendingRemoveEntry by remember(account.canonicalScope) { mutableStateOf<SnapshotJournalEntry?>(null) }
    var pendingDeletePin by remember(account.canonicalScope) { mutableStateOf<SpatialPin?>(null) }
    var editingPin by remember(account.canonicalScope) { mutableStateOf<SpatialPin?>(null) }
    var inspecting360Entry by remember(account.canonicalScope) { mutableStateOf<SnapshotJournalEntry?>(null) }
    var activeComposerTour by remember(account.canonicalScope) { mutableStateOf<VirtualTour?>(null) }

    val journalRevision by host.snapshotJournalStore.revision.collectAsStateWithLifecycle()
    val entries by produceState<List<SnapshotJournalEntry>?>(
        initialValue = null,
        key1 = account.canonicalScope,
        key2 = journalRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            host.snapshotJournalStore.loadEntries(account.canonicalScope)
        }
    }
    val pinRevision by host.spatialPinStore.revision.collectAsStateWithLifecycle()
    val spatialPins by produceState<List<SpatialPin>?>(
        initialValue = null,
        key1 = account.canonicalScope,
        key2 = pinRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            host.spatialPinStore.loadPins(account.canonicalScope)
        }
    }

    val allEntries = entries.orEmpty()
    val all360Entries = remember(allEntries) { allEntries.filter { it.is360Panorama } }
    val defaultTourTitle = stringResource(FeatureWorldToolsR.string.virtual_tour_default_title)
    val startNewTourFrom: (SnapshotJournalEntry?) -> Unit = { seedEntry ->
        val tour = buildNewVirtualTour(seedEntry, all360Entries, defaultTourTitle)
        scope.launch(Dispatchers.IO) {
            val _ = host.virtualTourStore.upsertTour(account.canonicalScope, tour)
        }
        activeComposerTour = tour
    }
    val filteredEntries = remember(allEntries, searchQuery) {
        OfflineCompanionHubLogic.filterJournalEntries(allEntries, searchQuery)
    }
    val groupedRegions = remember(filteredEntries) {
        OfflineCompanionHubLogic.groupJournalEntriesByRegion(filteredEntries)
    }

    val allPins = spatialPins.orEmpty()
    val filteredPins = remember(allPins, searchQuery) {
        OfflineCompanionHubLogic.filterSpatialPins(allPins, searchQuery)
    }
    val groupedPinRegions = remember(filteredPins) {
        OfflineCompanionHubLogic.groupSpatialPinsByRegion(filteredPins)
    }

    val useUnifiedScroll = hubHeaderContent != null || LocalWindowLayoutClass.current.isCompactHeight
    val fieldNotesListState = rememberLazyListState()
    val snapshotsListState = rememberLazyListState()
    PreserveScrollTopOnFold(
        folded = useUnifiedScroll,
        enabled = selectedSection == OfflineTravelJournalSection.FIELD_NOTES,
        isAtTop = {
            fieldNotesListState.firstVisibleItemIndex == 0 && fieldNotesListState.firstVisibleItemScrollOffset == 0
        },
        requestScrollToTop = { fieldNotesListState.requestScrollToItem(0) },
    )
    PreserveScrollTopOnFold(
        folded = useUnifiedScroll,
        enabled = selectedSection == OfflineTravelJournalSection.SNAPSHOTS,
        isAtTop = {
            snapshotsListState.firstVisibleItemIndex == 0 && snapshotsListState.firstVisibleItemScrollOffset == 0
        },
        requestScrollToTop = { snapshotsListState.requestScrollToItem(0) },
    )
    val look = LocalLinkpointLook.current
    val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)

    val controlsContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_hub_journal_section_filter"),
            ) {
                ThemedChip(
                    label = { Text(stringResource(FeatureWorldToolsR.string.offline_hub_journal_filter_snapshots)) },
                    selected = selectedSection == OfflineTravelJournalSection.SNAPSHOTS,
                    onClick = { selectedSection = OfflineTravelJournalSection.SNAPSHOTS },
                    modifier = Modifier.testTag("offline_hub_journal_filter_snapshots"),
                )
                ThemedChip(
                    label = { Text(stringResource(FeatureWorldToolsR.string.offline_hub_journal_filter_field_notes)) },
                    selected = selectedSection == OfflineTravelJournalSection.FIELD_NOTES,
                    onClick = { selectedSection = OfflineTravelJournalSection.FIELD_NOTES },
                    modifier = Modifier.testTag("offline_hub_journal_filter_field_notes"),
                )
            }

            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.offline_hub_journal_search_label)) },
                placeholder = { Text(stringResource(FeatureWorldToolsR.string.offline_hub_journal_search_placeholder)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_journal_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(FeatureWorldToolsR.string.offline_hub_journal_clear_search_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_hub_journal_search_input"),
            )

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (statusIsError) cs.error else cs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus(msg)
                        .testTag("offline_hub_journal_status"),
                )
            }
        }
    }

    val fieldNotesItems: LazyListScope.() -> Unit = {
        for (group in groupedPinRegions) {
            item(key = "pin_header_${group.regionName}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            top = LocalLinkpointDensity.current.microSpacing,
                            bottom = headerExtraBottomSpace,
                        )
                        .testTag("offline_hub_field_notes_group_${group.regionName}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = group.regionName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = pluralStringResource(
                            ViewerResourceBridge.pluralResByName("offline_hub_field_notes_pin_count_format"),
                            group.pins.size,
                            group.pins.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    if (group.pins.size > 1) {
                        ThemedIconButton(
                            onClick = {
                                val packSlurl = SlurlParser.buildSpatialPinPackSlurl(
                                    regionName = group.regionName,
                                    pins = group.pins,
                                    packTitle = group.regionName,
                                )
                                if (packSlurl != null) {
                                    val failed = shareSpatialPinSlurl(context, packSlurl, shareChooserTitle, launchShareIntent).isFailure
                                    scope.launch {
                                        clipboard.setClipEntry(ClipData.newPlainText(slurlClipLabel, packSlurl).toClipEntry())
                                        statusMessage = if (failed) shareUnavailableMsg else packSlurlCopiedMsg
                                        statusIsError = failed
                                    }
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_field_notes_export_${group.regionName}"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Share,
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("spatial_pin_export_pack")),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            items(group.pins, key = { it.id }) { pin ->
                val landmarkItem = remember(pin) {
                    OfflineCompanionHubLogic.spatialPinToOfflineLandmarkItem(pin)
                }
                OfflineSpatialPinCard(
                    pin = pin,
                    landmarkItem = landmarkItem,
                    onSharePin = { slurl ->
                        val failed = shareSpatialPinSlurl(context, slurl, shareChooserTitle, launchShareIntent).isFailure
                        scope.launch {
                            clipboard.setClipEntry(ClipData.newPlainText(slurlClipLabel, slurl).toClipEntry())
                            statusMessage = if (failed) shareUnavailableMsg else pinSlurlCopiedMsg
                            statusIsError = failed
                        }
                    },
                    onConnectAndTeleport = { item -> onConnectAndTeleport(item) },
                    onEditPin = { editingPin = pin },
                    onDeletePin = { pendingDeletePin = pin },
                )
            }
        }
    }

    val snapshotItems: LazyListScope.() -> Unit = {
        item(key = "virtual_tours_section") {
            OfflineVirtualToursCard(
                host = host,
                accountScope = account.canonicalScope,
                canCreateTour = all360Entries.isNotEmpty(),
                onCreateTour = { startNewTourFrom(null) },
                onOpenTour = { activeComposerTour = it },
                onDeleteTour = { tour ->
                    scope.launch(Dispatchers.IO) {
                        val _ = host.virtualTourStore.deleteTour(account.canonicalScope, tour.id)
                    }
                },
            )
        }
        for (group in groupedRegions) {
            val headerKey = group.regionName.orEmpty()
            item(key = "header_$headerKey") {
                val headerLabel = group.regionName
                    ?: stringResource(FeatureWorldToolsR.string.offline_hub_journal_location_hidden_group)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = LocalLinkpointDensity.current.microSpacing, bottom = headerExtraBottomSpace)
                        .testTag("offline_hub_journal_group_$headerKey"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = headerLabel,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = pluralStringResource(
                            ViewerResourceBridge.pluralResByName("offline_hub_journal_photo_count"),
                            group.entries.size,
                            group.entries.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            items(group.entries, key = { it.id }) { entry ->
                val landmarkItem = remember(entry) {
                    OfflineCompanionHubLogic.journalEntryToOfflineLandmarkItem(entry)
                }
                OfflineJournalEntryCard(
                    host = host,
                    accountScope = account.canonicalScope,
                    entry = entry,
                    landmarkItem = landmarkItem,
                    onCopySlurl = { slurl ->
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText(slurlClipLabel, slurl).toClipEntry(),
                            )
                            statusMessage = slurlCopiedMsg
                            statusIsError = false
                        }
                    },
                    onShareSlurl = { slurl ->
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, slurl)
                        }
                        val chooser = Intent.createChooser(shareIntent, shareChooserTitle)
                        val _ = runCatching {
                            if (launchShareIntent != null) {
                                launchShareIntent(chooser)
                            } else {
                                context.startActivity(chooser)
                            }
                        }.onFailure { error ->
                            if (error is CancellationException) throw error
                            statusMessage = context.getString(ViewerResourceBridge.stringResByName("offline_hub_journal_share_failed"))
                            statusIsError = true
                        }
                    },
                    onConnectAndTeleport = { item -> onConnectAndTeleport(item) },
                    onRemoveEntry = { pendingRemoveEntry = entry },
                    onOpen360Viewer = if (entry.is360Panorama) {
                        { inspecting360Entry = entry }
                    } else {
                        null
                    },
                    onCreateTourFromEntry = if (entry.is360Panorama) {
                        { startNewTourFrom(entry) }
                    } else {
                        null
                    },
                )
            }
        }
    }

    val latestControlsContent by rememberUpdatedState(controlsContent)
    val controlsFocusController = rememberMovableFocusController(useUnifiedScroll)
    val currentControlsFocusController = rememberUpdatedState(controlsFocusController)
    val movableControlsContent = remember {
        movableContentOf {
            Box(modifier = Modifier.movableFocusPreserving(currentControlsFocusController.value)) {
                latestControlsContent()
            }
        }
    }

    if (useUnifiedScroll) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_journal_tab"),
        ) {
            if (selectedSection == OfflineTravelJournalSection.FIELD_NOTES) {
                LazyColumn(
                    state = fieldNotesListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("offline_hub_field_notes_list"),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                    contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                ) {
                    hubHeaderContent?.let { header ->
                        item(key = "offline_hub_journal_hub_header") {
                            header()
                        }
                    }
                    item(key = "offline_hub_journal_controls") {
                        movableControlsContent()
                    }
                    when {
                        spatialPins == null -> {
                            item(key = "offline_hub_field_notes_loading") {
                                SkeletonCardList(modifier = Modifier.fillMaxWidth())
                            }
                        }

                        groupedPinRegions.isEmpty() -> {
                            val emptyTextRes = if (allPins.isEmpty()) {
                                FeatureWorldToolsR.string.offline_hub_field_notes_empty
                            } else {
                                FeatureWorldToolsR.string.offline_hub_field_notes_empty_search
                            }
                            item(key = "offline_hub_field_notes_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = LocalLinkpointDensity.current.sectionSpacing)
                                        .testTag("offline_hub_field_notes_empty"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(emptyTextRes),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        else -> fieldNotesItems()
                    }
                }
            } else {
                LazyColumn(
                    state = snapshotsListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("offline_hub_journal_list"),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                    contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                ) {
                    hubHeaderContent?.let { header ->
                        item(key = "offline_hub_journal_hub_header") {
                            header()
                        }
                    }
                    item(key = "offline_hub_journal_controls") {
                        movableControlsContent()
                    }
                    when {
                        entries == null -> {
                            item(key = "offline_hub_journal_loading") {
                                SkeletonCardList(modifier = Modifier.fillMaxWidth())
                            }
                        }

                        groupedRegions.isEmpty() -> {
                            val emptyTextRes = if (allEntries.isEmpty()) {
                                FeatureWorldToolsR.string.offline_hub_journal_empty
                            } else {
                                FeatureWorldToolsR.string.offline_hub_journal_empty_search
                            }
                            item(key = "offline_hub_journal_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = LocalLinkpointDensity.current.sectionSpacing)
                                        .testTag("offline_hub_journal_empty"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(emptyTextRes),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        else -> snapshotItems()
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_journal_tab"),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            movableControlsContent()

            if (selectedSection == OfflineTravelJournalSection.FIELD_NOTES) {
                when {
                    spatialPins == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            SkeletonCardList(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    groupedPinRegions.isEmpty() -> {
                        val emptyTextRes = if (allPins.isEmpty()) {
                            FeatureWorldToolsR.string.offline_hub_field_notes_empty
                        } else {
                            FeatureWorldToolsR.string.offline_hub_field_notes_empty_search
                        }
                        OfflineJournalEmptyPlaceholder(
                            textRes = emptyTextRes,
                            tag = "offline_hub_field_notes_empty",
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }

                    else -> {
                        LazyColumn(
                            state = fieldNotesListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("offline_hub_field_notes_list"),
                            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                            contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                        ) {
                            fieldNotesItems()
                        }
                    }
                }
            } else {
                when {
                    entries == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            SkeletonCardList(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    groupedRegions.isEmpty() -> {
                        val emptyTextRes = if (allEntries.isEmpty()) {
                            FeatureWorldToolsR.string.offline_hub_journal_empty
                        } else {
                            FeatureWorldToolsR.string.offline_hub_journal_empty_search
                        }
                        OfflineJournalEmptyPlaceholder(
                            textRes = emptyTextRes,
                            tag = "offline_hub_journal_empty",
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }

                    else -> {
                        LazyColumn(
                            state = snapshotsListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("offline_hub_journal_list"),
                            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                            contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                        ) {
                            snapshotItems()
                        }
                    }
                }
            }
        }
    }

    OfflineTravelJournalDialogs(
        host = host,
        accountScope = account.canonicalScope,
        all360Entries = all360Entries,
        inspecting360Entry = inspecting360Entry,
        activeComposerTour = activeComposerTour,
        pendingRemoveEntry = pendingRemoveEntry,
        pendingDeletePin = pendingDeletePin,
        editingPin = editingPin,
        slurlClipLabel = slurlClipLabel,
        slurlCopiedMsg = slurlCopiedMsg,
        shareChooserTitle = shareChooserTitle,
        launchShareIntent = launchShareIntent,
        onClearInspecting360 = { inspecting360Entry = null },
        onCreateTourFrom = { entry ->
            inspecting360Entry = null
            startNewTourFrom(entry)
        },
        onClearComposerTour = { activeComposerTour = null },
        onClearPendingRemove = { pendingRemoveEntry = null },
        onClearPendingDeletePin = { pendingDeletePin = null },
        onClearEditingPin = { editingPin = null },
        onStatusMessage = { msg, err ->
            statusMessage = msg
            statusIsError = err
        },
        onConnectAndTeleport = onConnectAndTeleport,
    )
}

@Composable
private fun OfflineJournalEmptyPlaceholder(
    textRes: Int,
    tag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = modifier.testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(textRes),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
        )
    }
}

@Composable
private fun OfflineSpatialPinCard(
    pin: SpatialPin,
    landmarkItem: OfflineLandmarkItem?,
    onSharePin: (String) -> Unit,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
    onEditPin: () -> Unit,
    onDeletePin: () -> Unit,
) {
    val slurl = remember(pin) { SlurlParser.buildSpatialPinSlurl(pin) }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_hub_field_note_card_${pin.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val glassEnabled = LocalGlassEffectsEnabled.current
        val cardSurface = if (look.cardSurface == Color.Transparent) contentCs.surface else look.cardSurface
        val frostedEnvelope = if (glassEnabled) look.frostedCardEnvelope else emptyList()
        val accent = remember(pin.color, cardSurface, contentCs, look, frostedEnvelope) {
            resolveSpatialPinBadgeAccentColor(
                pinColor = pin.color,
                containerSurface = cardSurface,
                colorScheme = contentCs,
                look = look,
                frostedEnvelope = frostedEnvelope,
            )
        }
        val density = look.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(look.badgeShape)
                        .background(
                            contentCs.themedSurfaceTint(
                                tint = accent,
                                alpha = SPATIAL_PIN_BADGE_FILL_ALPHA,
                                opaqueFallback = ColorContrast.blend(cardSurface, accent, SPATIAL_PIN_BADGE_FILL_ALPHA),
                            ),
                        )
                        .themedBorder(width = look.emphasisBorderWidth(1.5.dp), color = accent, shape = look.badgeShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = spatialPinCategoryIcon(pin.category),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pin.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.spatial_pin_coords_format,
                            pin.regionName,
                            pin.x.roundToInt(),
                            pin.y.roundToInt(),
                            pin.z.roundToInt(),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedIconButton(
                    onClick = onEditPin,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("offline_hub_field_note_edit_${pin.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(FeatureWorldToolsR.string.spatial_pin_edit_cd),
                        modifier = Modifier.size(18.dp),
                    )
                }
                ThemedIconButton(
                    onClick = onDeletePin,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("offline_hub_field_note_delete_${pin.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Trash,
                        contentDescription = stringResource(FeatureWorldToolsR.string.spatial_pin_delete_cd),
                        tint = contentCs.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (pin.note.isNotBlank()) {
                Text(
                    text = pin.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            val connectTeleportLabel = stringResource(ViewerResourceBridge.stringResByName("offline_hub_landmarks_connect_teleport"))
            val sharePinLabel = stringResource(ViewerResourceBridge.stringResByName("spatial_pin_share_pin"))
            val actionSpacing = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = actionSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                actions = buildList {
                    if (landmarkItem != null) {
                        add(
                            AdaptiveCardButtonAction(
                                label = connectTeleportLabel,
                                onClick = { onConnectAndTeleport(landmarkItem) },
                                variant = ThemedButtonVariant.PRIMARY,
                                testTag = "offline_hub_field_note_tp_${pin.id}",
                            ),
                        )
                    }
                    if (slurl.isNotBlank()) {
                        add(
                            AdaptiveCardButtonAction(
                                label = sharePinLabel,
                                onClick = { onSharePin(slurl) },
                                icon = LinkpointIcons.Action.Share,
                                variant = ThemedButtonVariant.OUTLINED,
                                testTag = "offline_hub_field_note_share_${pin.id}",
                            ),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun OfflineJournalEntryCard(
    host: ViewerHost,
    accountScope: String,
    entry: SnapshotJournalEntry,
    landmarkItem: OfflineLandmarkItem?,
    onCopySlurl: (String) -> Unit,
    onShareSlurl: (String) -> Unit,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
    onRemoveEntry: () -> Unit,
    onOpen360Viewer: (() -> Unit)? = null,
    onCreateTourFromEntry: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val activeLocaleTags = config.locales.toLanguageTags()
    val activeLocale = config.locales.get(0) ?: Locale.getDefault()
    val density = LocalLinkpointLook.current.densityTokens

    val thumbnailBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = entry.id,
        key3 = entry.hasThumbnail,
    ) {
        value = if (entry.hasThumbnail) {
            withContext(Dispatchers.IO) {
                host.snapshotJournalStore.loadThumbnailBitmap(accountScope, entry.id)
            }
        } else {
            null
        }
    }
    DisposableEffect(thumbnailBitmap) {
        val current = thumbnailBitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }
    val externalUriResolvable by produceState<Boolean?>(
        initialValue = null,
        key1 = entry.contentUri,
    ) {
        value = withContext(Dispatchers.IO) {
            SnapshotJournalStore.isContentUriResolvable(context, entry.contentUri)
        }
    }
    val imageBitmap = remember(thumbnailBitmap) {
        thumbnailBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val formattedDate = remember(entry.capturedAtEpochMs, activeLocaleTags, activeLocale) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(activeLocale)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(entry.capturedAtEpochMs))
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_hub_journal_card_${entry.id}"),
        contentPadding = PaddingValues(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(LocalLinkpointLook.current.cardShape)
                    .background(contentCs.surfaceContainerHigh)
                    .then(
                        if (entry.is360Panorama && onOpen360Viewer != null) {
                            Modifier
                                .themedAudioClickable(
                                    shape = LocalLinkpointLook.current.cardShape,
                                    onClick = onOpen360Viewer,
                                )
                                .testTag("offline_hub_journal_360_preview_${entry.id}")
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (imageBitmap != null) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = entry.regionName ?: entry.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = LinkpointIcons.Media.Camera,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("offline_hub_journal_fallback_icon_${entry.id}"),
                    )
                }
                if (entry.is360Panorama) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .clip(LocalLinkpointLook.current.badgeShape)
                            .background(contentCs.primaryContainer)
                            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp)
                            .testTag("offline_hub_journal_360_badge_${entry.id}"),
                    ) {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("offline_hub_journal_360_badge")),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onPrimaryContainer,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Text(
                    text = landmarkItem?.title ?: entry.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = landmarkItem?.coordinatesLabel
                        ?: stringResource(FeatureWorldToolsR.string.offline_hub_journal_location_hidden),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )

                if (externalUriResolvable == false) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.offline_hub_journal_file_missing),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.error,
                        modifier = Modifier.testTag("offline_hub_journal_missing_${entry.id}"),
                    )
                }

                if (entry.is360Panorama && onOpen360Viewer != null && onCreateTourFromEntry != null) {
                    val actionPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp)
                    val actionSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                    AdaptiveCardActionBar(
                        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                        horizontalSpacing = actionSpacing,
                        verticalSpacing = actionSpacing,
                        actions = listOf(
                            AdaptiveCardButtonAction(
                                label = stringResource(FeatureWorldToolsR.string.virtual_tour_open_360_viewer),
                                onClick = onOpen360Viewer,
                                icon = LinkpointIcons.Media.Panorama360,
                                variant = ThemedButtonVariant.TONAL,
                                contentPadding = actionPadding,
                                testTag = "offline_hub_journal_open_360_${entry.id}",
                            ),
                            AdaptiveCardButtonAction(
                                label = stringResource(FeatureWorldToolsR.string.virtual_tour_create_button),
                                onClick = onCreateTourFromEntry,
                                icon = LinkpointIcons.Action.Add,
                                variant = ThemedButtonVariant.OUTLINED,
                                contentPadding = actionPadding,
                                testTag = "offline_hub_journal_create_tour_${entry.id}",
                            ),
                        ),
                    )
                }

                if (landmarkItem != null) {
                    val actionPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp)
                    val actionSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                    AdaptiveCardActionBar(
                        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                        horizontalSpacing = actionSpacing,
                        verticalSpacing = actionSpacing,
                        actions = listOf(
                            AdaptiveCardButtonAction(
                                label = stringResource(ViewerResourceBridge.stringResByName("offline_hub_landmarks_copy_slurl")),
                                onClick = { onCopySlurl(landmarkItem.slurl) },
                                icon = LinkpointIcons.Action.Copy,
                                variant = ThemedButtonVariant.OUTLINED,
                                contentPadding = actionPadding,
                                testTag = "offline_hub_journal_copy_slurl_${entry.id}",
                            ),
                            AdaptiveCardButtonAction(
                                label = stringResource(FeatureWorldToolsR.string.offline_hub_journal_share_slurl),
                                onClick = { onShareSlurl(landmarkItem.slurl) },
                                icon = LinkpointIcons.Action.Share,
                                variant = ThemedButtonVariant.OUTLINED,
                                contentPadding = actionPadding,
                                testTag = "offline_hub_journal_share_slurl_${entry.id}",
                            ),
                        ),
                    )

                    ThemedButton(
                        onClick = { onConnectAndTeleport(landmarkItem) },
                        variant = ThemedButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_hub_journal_connect_teleport_${entry.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Login,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("offline_hub_landmarks_connect_teleport")),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ThemedHorizontalDivider(
                    style = ThemedDividerStyle.SUBTLE,
                    modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing),
                )

                ThemedButton(
                    onClick = onRemoveEntry,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_hub_journal_remove_${entry.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.offline_hub_journal_remove))
                }
            }
        }
    }
}

private fun buildNewVirtualTour(
    seedEntry: SnapshotJournalEntry?,
    all360Entries: List<SnapshotJournalEntry>,
    defaultTourTitle: String,
): VirtualTour {
    val orderedSeeds = buildList {
        if (seedEntry != null) add(seedEntry)
        for (candidate in all360Entries) {
            if (none { it.id == candidate.id }) {
                add(candidate)
            }
            if (size >= 2) break
        }
    }
    val scenes = orderedSeeds.map { entry ->
        val sceneTitle = entry.parcelName?.takeIf { it.isNotBlank() }
            ?: entry.regionName?.takeIf { it.isNotBlank() }
            ?: entry.fileName
        VirtualTourScene(
            id = UUID.randomUUID().toString(),
            journalEntryId = entry.id.toString(),
            title = sceneTitle,
        )
    }
    return VirtualTour(
        id = UUID.randomUUID().toString(),
        title = seedEntry?.regionName?.takeIf { it.isNotBlank() } ?: defaultTourTitle,
        scenes = scenes,
    ).sanitized()
}

@Composable
private fun OfflineTravelJournalDialogs(
    host: ViewerHost,
    accountScope: String,
    all360Entries: List<SnapshotJournalEntry>,
    inspecting360Entry: SnapshotJournalEntry?,
    activeComposerTour: VirtualTour?,
    pendingRemoveEntry: SnapshotJournalEntry?,
    pendingDeletePin: SpatialPin?,
    editingPin: SpatialPin?,
    slurlClipLabel: String,
    slurlCopiedMsg: String,
    shareChooserTitle: String,
    launchShareIntent: ((Intent) -> Unit)?,
    onClearInspecting360: () -> Unit,
    onCreateTourFrom: (SnapshotJournalEntry) -> Unit,
    onClearComposerTour: () -> Unit,
    onClearPendingRemove: () -> Unit,
    onClearPendingDeletePin: () -> Unit,
    onClearEditingPin: () -> Unit,
    onStatusMessage: (String, Boolean) -> Unit,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    inspecting360Entry?.let { entry ->
        Offline360InspectorModal(
            entry = entry,
            onDismiss = onClearInspecting360,
            onCreateTour = { onCreateTourFrom(entry) },
            onCopySlurl = { slurl ->
                scope.launch {
                    clipboard.setClipEntry(ClipData.newPlainText(slurlClipLabel, slurl).toClipEntry())
                    onStatusMessage(slurlCopiedMsg, false)
                }
            },
            onShareSlurl = { slurl ->
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, slurl)
                }
                val chooser = Intent.createChooser(shareIntent, shareChooserTitle)
                val _ = runCatching {
                    if (launchShareIntent != null) launchShareIntent(chooser) else context.startActivity(chooser)
                }
            },
            onConnectAndTeleport = { item ->
                onClearInspecting360()
                onConnectAndTeleport(item)
            },
        )
    }

    activeComposerTour?.let { tour ->
        VirtualTourComposerModal(
            host = host,
            accountScope = accountScope,
            initialTour = tour,
            available360Entries = all360Entries,
            onConnectAndTeleport = { item ->
                onClearComposerTour()
                onConnectAndTeleport(item)
            },
            launchShareIntent = launchShareIntent,
            onDismiss = onClearComposerTour,
        )
    }

    pendingRemoveEntry?.let { entryToRemove ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.offline_hub_journal_remove_confirm_title),
            message = stringResource(FeatureWorldToolsR.string.offline_hub_journal_remove_confirm_body),
            confirmLabel = stringResource(FeatureWorldToolsR.string.offline_hub_journal_remove),
            onConfirm = {
                onClearPendingRemove()
                scope.launch {
                    val _ = withContext(Dispatchers.IO) {
                        host.snapshotJournalStore.removeEntry(accountScope, entryToRemove.id)
                    }
                    onStatusMessage(
                        context.getString(ViewerResourceBridge.stringResByName("offline_hub_journal_entry_removed")),
                        false,
                    )
                }
            },
            onDismiss = onClearPendingRemove,
            confirmTestTag = "offline_hub_journal_remove_confirm",
            dismissTestTag = "offline_hub_journal_remove_cancel",
        )
    }

    pendingDeletePin?.let { pinToDelete ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.spatial_pin_delete_confirm_title),
            message = stringResource(FeatureWorldToolsR.string.spatial_pin_delete_confirm_body, pinToDelete.title),
            confirmLabel = stringResource(FeatureWorldToolsR.string.spatial_pin_delete_action),
            onConfirm = {
                onClearPendingDeletePin()
                scope.launch {
                    val _ = withContext(Dispatchers.IO) {
                        host.spatialPinStore.deletePin(accountScope, pinToDelete.id)
                    }
                }
            },
            onDismiss = onClearPendingDeletePin,
            confirmTestTag = "offline_hub_field_notes_delete_confirm",
            dismissTestTag = "offline_hub_field_notes_delete_cancel",
        )
    }

    editingPin?.let { pinToEdit ->
        SpatialPinEditorSheet(
            existingPin = pinToEdit,
            regionName = pinToEdit.regionName,
            x = pinToEdit.x,
            y = pinToEdit.y,
            z = pinToEdit.z,
            gridKey = pinToEdit.gridScope,
            onSave = { updated ->
                onClearEditingPin()
                scope.launch {
                    val _ = withContext(Dispatchers.IO) {
                        host.spatialPinStore.upsertPin(accountScope, updated)
                    }
                }
            },
            onDismiss = onClearEditingPin,
        )
    }
}

@Composable
private fun OfflineVirtualToursCard(
    host: ViewerHost,
    accountScope: String,
    canCreateTour: Boolean,
    onCreateTour: () -> Unit,
    onOpenTour: (VirtualTour) -> Unit,
    onDeleteTour: (VirtualTour) -> Unit,
) {
    val tourRevision by host.virtualTourStore.revision.collectAsStateWithLifecycle()
    val savedTours by produceState<List<VirtualTour>>(
        initialValue = emptyList(),
        key1 = accountScope,
        key2 = tourRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            host.virtualTourStore.loadTours(accountScope)
        }
    }
    if (!canCreateTour && savedTours.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_hub_virtual_tours_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = density.itemArrangement,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = density.listArrangement,
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.virtual_tour_saved_tours_header),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (canCreateTour) {
                    ThemedButton(
                        onClick = onCreateTour,
                        variant = ThemedButtonVariant.PRIMARY,
                        contentPadding = density.buttonContentPadding,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 36.dp)
                            .testTag("offline_hub_create_tour_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(density.microSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.virtual_tour_create_button))
                    }
                }
            }
            if (savedTours.isNotEmpty()) {
                Column(verticalArrangement = density.itemArrangement) {
                    for (tour in savedTours) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(look.tileShape)
                                .background(cs.surfaceContainerHigh)
                                .themedAudioClickable(shape = look.tileShape) { onOpenTour(tour) }
                                .padding(horizontal = density.controlHorizontalPadding, vertical = density.rowVerticalPadding)
                                .testTag("offline_hub_saved_tour_${tour.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = density.listArrangement,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tour.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(
                                        FeatureWorldToolsR.string.virtual_tour_scene_count_badge,
                                        tour.scenes.size,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            ThemedIconButton(
                                onClick = { onDeleteTour(tour) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = density.minTouchTarget, minHeight = density.minTouchTarget)
                                    .testTag("offline_hub_delete_tour_${tour.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.DeleteOutline,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.virtual_tour_delete_tour_cd),
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Offline360InspectorModal(
    entry: SnapshotJournalEntry,
    onDismiss: () -> Unit,
    onCreateTour: () -> Unit,
    onCopySlurl: (String) -> Unit,
    onShareSlurl: (String) -> Unit,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalLinkpointDensity.current
    val landmarkItem = remember(entry) {
        OfflineCompanionHubLogic.journalEntryToOfflineLandmarkItem(entry)
    }
    val loadedPanorama by produceState<LoadedSphericalPanorama?>(
        initialValue = null,
        key1 = entry.contentUri,
    ) {
        value = withContext(Dispatchers.IO) {
            SphericalBitmapLoader.loadFromContentUri(context, entry.contentUri)
        }
    }
    DisposableEffect(loadedPanorama) {
        val current = loadedPanorama?.bitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }
    SphericalFullscreenViewerModal(
        title = landmarkItem?.title ?: entry.fileName,
        subtitle = landmarkItem?.coordinatesLabel,
        bitmap = loadedPanorama?.bitmap,
        initialYawDeg = loadedPanorama?.poseHeadingDegrees ?: 0f,
        isMissingImage = loadedPanorama == null,
        labels = SphericalViewerLabels(
            paneTitle = stringResource(FeatureWorldToolsR.string.virtual_tour_open_360_viewer),
            backCd = stringResource(FeatureWorldToolsR.string.virtual_tour_back_cd),
            gyroLabel = stringResource(FeatureWorldToolsR.string.virtual_tour_gyro_label),
            gyroOffLabel = stringResource(FeatureWorldToolsR.string.virtual_tour_gyro_off),
            centerLabel = stringResource(FeatureWorldToolsR.string.virtual_tour_center_label),
            missingImageTitle = stringResource(FeatureWorldToolsR.string.virtual_tour_missing_scene_title),
            missingImageSubtitle = stringResource(FeatureWorldToolsR.string.virtual_tour_missing_scene_subtitle),
        ),
        onDismiss = onDismiss,
        topTrailingContent = {
            ThemedButton(
                onClick = onCreateTour,
                variant = ThemedButtonVariant.PRIMARY,
                contentPadding = density.buttonContentPadding,
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .testTag("spherical_fullscreen_create_tour"),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.virtual_tour_create_button),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
        bottomBarContent = if (landmarkItem != null) {
            {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = density.listArrangement,
                ) {
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ThemedButton(
                            onClick = { onCopySlurl(landmarkItem.slurl) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("spherical_fullscreen_copy_slurl"),
                        ) {
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("offline_hub_landmarks_copy_slurl")),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ThemedButton(
                            onClick = { onShareSlurl(landmarkItem.slurl) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("spherical_fullscreen_share_slurl"),
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.offline_hub_journal_share_slurl),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    ThemedButton(
                        onClick = { onConnectAndTeleport(landmarkItem) },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = density.minTouchTarget)
                            .testTag("spherical_fullscreen_connect_teleport"),
                    ) {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("offline_hub_landmarks_connect_teleport")),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            null
        },
    )
}

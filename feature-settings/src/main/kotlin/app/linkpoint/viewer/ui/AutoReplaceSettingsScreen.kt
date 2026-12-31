package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.AutoReplaceImportFailureReason
import app.linkpoint.core.chat.AutoReplaceImportResult
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.AutoReplaceLlsdCodec
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentReadResult
import app.linkpoint.viewer.data.SafDocumentReader
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalModalTransitionAudioActive
import app.linkpoint.viewer.ui.components.LocalPanelSpineHeaderHeightReporter
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DEFAULT_EXPORT_FILENAME = "autoreplace.xml"

private data class EntryEditorRequest(
    val listName: String,
    val originalKeyword: String? = null,
    val initialKeyword: String = "",
    val initialReplacement: String = "",
)

/**
 * Full-screen Material 3 management UI for Firestorm-compatible chat auto-replace lists.
 *
 * Supports toggling Auto-Replace, importing/exporting Firestorm `autoreplace.xml` LLSD files via
 * Storage Access Framework, creating/deleting/reordering priority lists, and editing keyword-to-
 * replacement pairs. All interactive controls maintain >= 48dp touch targets.
 */
@Composable
fun AutoReplaceSettingsScreen(
    host: ViewerHost,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInModal: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled by host.chatAutoReplaceEnabled.collectAsStateWithLifecycle()
    val lists by host.chatAutoReplaceLists.collectAsStateWithLifecycle()

    var selectedListName by rememberSaveable { mutableStateOf(lists.firstOrNull()?.name.orEmpty()) }
    val selectedList: AutoReplaceList? = remember(lists, selectedListName) {
        lists.firstOrNull { it.name == selectedListName } ?: lists.firstOrNull()
    }
    if (selectedList != null && selectedList.name != selectedListName) {
        selectedListName = selectedList.name
    }

    var statusBanner by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    var showNewListDialog by remember { mutableStateOf(false) }
    var deleteCandidateList by remember { mutableStateOf<AutoReplaceList?>(null) }
    var entryEditorRequest by remember { mutableStateOf<EntryEditorRequest?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    SafDocumentReader.readDocument(
                        context = ctx,
                        uri = uri,
                        maxBytes = AutoReplaceLlsdCodec.MAX_IMPORT_BYTES.toLong(),
                    )
                }
                when (readResult) {
                    is SafDocumentReadResult.Success -> {
                        val rawXml = readResult.bytes.toString(Charsets.UTF_8)
                        when (val parsed = AutoReplaceLlsdCodec.importFromXml(rawXml)) {
                            is AutoReplaceImportResult.Success -> {
                                host.importAutoReplaceLists(parsed.lists)
                                parsed.lists.firstOrNull()?.let { selectedListName = it.name }
                                statusIsError = false
                                statusBanner = ctx.resources.getQuantityString(
                                    ViewerResourceBridge.pluralResByName("settings_auto_replace_import_success", "Imported %1\$d replacement list.", "Imported %1\$d replacement lists."),
                                    parsed.lists.size,
                                    parsed.lists.size,
                                )
                            }

                            is AutoReplaceImportResult.Failure -> {
                                statusIsError = true
                                statusBanner = formatAutoReplaceImportError(ctx, parsed.reason)
                            }
                        }
                    }

                    is SafDocumentReadResult.TooLarge -> {
                        statusIsError = true
                        statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("settings_auto_replace_import_too_large", "Selected file is too large to import."))
                    }

                    is SafDocumentReadResult.Unreadable -> {
                        statusIsError = true
                        statusBanner = ctx.getString(
                            ViewerResourceBridge.stringResByName("settings_auto_replace_import_read_error", "Could not read file: %1\$s"),
                            readResult.message,
                        )
                    }
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/xml"),
    ) { uri: Uri? ->
        if (uri != null) {
            val xmlPayload = AutoReplaceLlsdCodec.exportToXml(lists)
            scope.launch {
                val writeOutcome = withContext(Dispatchers.IO) {
                    SafDocumentWriter.writeText(ctx, uri, xmlPayload)
                }
                writeOutcome.fold(
                    onSuccess = {
                        statusIsError = false
                        statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("settings_auto_replace_export_success", "Exported auto-replace lists to LLSD XML."))
                    },
                    onFailure = { err ->
                        statusIsError = true
                        statusBanner = ctx.getString(
                            ViewerResourceBridge.stringResByName("settings_auto_replace_export_failed", "Could not export lists: %1\$s"),
                            err.toUserFacingError(
                                context = ctx,
                                fallbackResId = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
                                logTag = "AutoReplaceSettings",
                            ),
                        )
                    },
                )
            }
        }
    }

    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val isEditorialHeader = look.look.head == HeadStyle.EDITORIAL ||
        layout.navChrome == NavChrome.BOTTOM_EDITORIAL

    PredictiveBackContentHost(
        enabled = true,
        onBack = onBack,
        registerSoftKeys = !embeddedInModal,
        modifier = modifier.fillMaxSize(),
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag("auto_replace_settings_screen"),
            containerColor = cs.surface,
            contentWindowInsets = if (embeddedInModal) WindowInsets(0) else safeAreaChromeInsets(),
            topBar = {
                val reportHeaderHeight = LocalPanelSpineHeaderHeightReporter.current
                ThemedSurface(
                    role = ThemedSurfaceRole.PANEL,
                    containerColor = if (isEditorialHeader) cs.surface else cs.surfaceContainer,
                    useDefaultBorder = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (reportHeaderHeight != null) {
                                Modifier.onSizeChanged { reportHeaderHeight(it.height) }
                            } else {
                                Modifier
                            },
                        )
                        .testTag("auto_replace_top_bar"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    ResponsiveReadingChromeContainer {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (embeddedInModal) Modifier else Modifier.safeTopBarPadding())
                                    .defaultMinSize(minHeight = 64.dp)
                                    .padding(horizontal = densityTokens.listSpacing)
                                    .testTag("auto_replace_top_bar_content"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            ) {
                                ThemedIconButton(
                                    onClick = onBack,
                                    playInteractionSound = !LocalModalTransitionAudioActive.current,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = densityTokens.minTouchTarget, minHeight = densityTokens.minTouchTarget)
                                        .testTag("auto_replace_back_button"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.Back,
                                        contentDescription = viewerStringResource("settings_auto_replace_back_cd", "Back"),
                                    )
                                }
                                val topBarTitleStyle = if (isEditorialHeader) {
                                    LayoutPacks.editorialMastheadTitleStyle(layout, MaterialTheme.typography)
                                } else {
                                    MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    text = viewerStringResource("settings_auto_replace_screen_title", "Auto-Replace Settings"),
                                    style = topBarTitleStyle,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.semantics { heading() },
                                )
                            }
                            if (isEditorialHeader) {
                                ThemedHorizontalDivider(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("auto_replace_editorial_divider"),
                                    style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                                )
                            }
                        }
                    }
                }
            },
        ) { innerPadding ->
            ResponsiveLazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = densityTokens.screenContentPadding,
            ) {
                // 1. Master Toggle Card
                item(key = "master_toggle_card") {
                    ThemedCard(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val frostedCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.cardPadding),
                        ) {
                            val enableTitle = viewerStringResource("settings_auto_replace_enable_title", "Enable Auto-Replace")
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = enableTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = frostedCs.onSurface,
                                )
                                Text(
                                    text = viewerStringResource("settings_auto_replace_enable_subtitle", "Expand chat keywords automatically as you type"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = frostedCs.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            ThemedSwitch(
                                checked = enabled,
                                onCheckedChange = { host.setChatAutoReplaceEnabled(it) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = densityTokens.minTouchTarget, minHeight = densityTokens.minTouchTarget)
                                    .semantics { contentDescription = enableTitle }
                                    .testTag("auto_replace_master_switch"),
                            )
                        }
                    }
                }

                // 2. Import List / Export List Action Row
                item(key = "import_export_row") {
                    AdaptiveCompactActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (look.cardStackSpacing == 0.dp) {
                                    Modifier.padding(vertical = look.listSpacing)
                                } else {
                                    Modifier
                                },
                            ),
                        spacing = densityTokens.listSpacing,
                        primaryAction = { actionModifier ->
                            ThemedButton(
                                onClick = {
                                    val _ = importLauncher.safeLaunch(arrayOf("text/xml", "application/xml", "*/*")) {
                                        statusIsError = true
                                        statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                                    }
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = actionModifier
                                    .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                                    .testTag("auto_replace_import_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Upload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(densityTokens.itemSpacing))
                                Text(viewerStringResource("settings_auto_replace_import_list", "Import List"))
                            }
                        },
                        secondaryAction = { actionModifier ->
                            ThemedButton(
                                onClick = {
                                    val _ = exportLauncher.safeLaunch(DEFAULT_EXPORT_FILENAME) {
                                        statusIsError = true
                                        statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                                    }
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = actionModifier
                                    .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                                    .testTag("auto_replace_export_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(densityTokens.itemSpacing))
                                Text(viewerStringResource("settings_auto_replace_export_list", "Export List"))
                            }
                        },
                    )
                }

                // Optional inline status / validation error banner
                statusBanner?.let { bannerText ->
                    item(key = "status_banner") {
                        ThemedInlineStatusBanner(
                            message = bannerText,
                            tone = if (statusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
                            icon = null,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            liveRegionAnnouncement = if (statusIsError) null else bannerText,
                            modifier = Modifier
                                .then(
                                    if (look.cardStackSpacing == 0.dp) {
                                        Modifier.padding(bottom = look.listSpacing)
                                    } else {
                                        Modifier
                                    },
                                )
                                .testTag("auto_replace_status_banner"),
                        )
                    }
                }

                // 3. Replacement Lists Section Header
                item(key = "lists_section_header") {
                    AdaptiveCompactEntityHeader(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (look.cardStackSpacing == 0.dp) {
                                    Modifier.padding(bottom = look.listSpacing)
                                } else {
                                    Modifier
                                },
                            ),
                        title = {
                            ThemedSectionTitle(
                                title = viewerStringResource("settings_auto_replace_lists_header", "Replacement Lists (Priority Order)"),
                            )
                        },
                        trailing = {
                            ThemedButton(
                                onClick = { showNewListDialog = true },
                                variant = ThemedButtonVariant.TEXT,
                                contentPadding = PaddingValues(
                                    horizontal = densityTokens.textButtonHorizontalPadding,
                                    vertical = densityTokens.microSpacing,
                                ),
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("auto_replace_new_list_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(densityTokens.microSpacing))
                                Text(viewerStringResource("settings_auto_replace_new_list", "New List"))
                            }
                        },
                    )
                }

                // 4. Stacked Priority List Cards
                if (lists.isEmpty()) {
                    item(key = "lists_empty") {
                        ThemedCard(
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val innerCs = MaterialTheme.colorScheme
                            Text(
                                text = viewerStringResource("settings_auto_replace_no_lists", "No replacement lists configured. Tap New List or Import List to add one."),
                                style = MaterialTheme.typography.bodyMedium,
                                color = innerCs.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    itemsIndexed(lists, key = { _, item -> "list_${item.name}" }) { index, list ->
                        AutoReplaceListCard(
                            list = list,
                            index = index,
                            lastIndex = lists.lastIndex,
                            isSelected = selectedList?.name == list.name,
                            onSelect = { selectedListName = list.name },
                            onMoveUp = { host.moveAutoReplaceList(index, -1) },
                            onMoveDown = { host.moveAutoReplaceList(index, +1) },
                            onDelete = { deleteCandidateList = list },
                        )
                    }
                }

                // 5. Entries Section Header & Divided Entries Card
                if (selectedList != null) {
                    item(key = "entries_section_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            ThemedSectionTitle(
                                title = viewerStringResource(
                                    "settings_auto_replace_entries_in_list",
                                    "Entries in %1\$s",
                                    selectedList.name,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            ThemedButton(
                                onClick = {
                                    entryEditorRequest = EntryEditorRequest(listName = selectedList.name)
                                },
                                variant = ThemedButtonVariant.TEXT,
                                contentPadding = PaddingValues(
                                    horizontal = densityTokens.textButtonHorizontalPadding,
                                    vertical = densityTokens.microSpacing,
                                ),
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("auto_replace_add_entry_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(densityTokens.microSpacing))
                                Text(viewerStringResource("settings_auto_replace_add_entry", "Add Entry"))
                            }
                        }
                    }

                    item(key = "entries_card_${selectedList.name}") {
                        AutoReplaceEntriesCard(
                            selectedList = selectedList,
                            onEditEntry = { keyword, replacement ->
                                entryEditorRequest = EntryEditorRequest(
                                    listName = selectedList.name,
                                    originalKeyword = keyword,
                                    initialKeyword = keyword,
                                    initialReplacement = replacement,
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    if (showNewListDialog) {
        NewAutoReplaceListDialog(
            existingNames = lists.map { it.name },
            onDismiss = { showNewListDialog = false },
            onCreate = { newName ->
                if (host.addAutoReplaceList(newName)) {
                    selectedListName = newName.trim()
                    showNewListDialog = false
                }
            },
        )
    }

    deleteCandidateList?.let { candidate ->
        AutoReplaceDeleteListDialog(
            candidate = candidate,
            onConfirm = {
                host.deleteAutoReplaceList(candidate.name)
                deleteCandidateList = null
            },
            onDismiss = { deleteCandidateList = null },
        )
    }

    entryEditorRequest?.let { req ->
        AutoReplaceEntryEditorDialog(
            request = req,
            onDismiss = { entryEditorRequest = null },
            onSave = { keyword, replacement ->
                host.upsertAutoReplaceEntry(
                    listName = req.listName,
                    originalKeyword = req.originalKeyword,
                    keyword = keyword,
                    replacement = replacement,
                )
                entryEditorRequest = null
            },
            onDelete = req.originalKeyword?.let { originalKey ->
                {
                    host.deleteAutoReplaceEntry(req.listName, originalKey)
                    entryEditorRequest = null
                }
            },
        )
    }
}

@Composable
private fun AutoReplaceListCard(
    list: AutoReplaceList,
    index: Int,
    lastIndex: Int,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    ThemedSurface(
        onClick = onSelect,
        role = ThemedSurfaceRole.CARD,
        border = if (isSelected) {
            look.borderStroke(color = cs.primary, width = look.emphasisBorderWidth(1.5.dp))
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                role = Role.Button
                selected = isSelected
            }
            .testTag("auto_replace_list_card_${list.name}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = densityTokens.cardPadding,
                    top = densityTokens.cardPadding,
                    bottom = densityTokens.cardPadding,
                    end = densityTokens.microSpacing,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = list.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = viewerPluralStringResource(
                        "settings_auto_replace_entry_count",
                        "%1\$d entry",
                        "%1\$d entries",
                        list.entries.size,
                        list.entries.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }
            ThemedIconButton(
                onClick = onMoveUp,
                enabled = index > 0,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("auto_replace_move_up_${list.name}"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ArrowUpward,
                    contentDescription = viewerStringResource(
                        "settings_auto_replace_move_up_cd",
                        "Move %1\$s up",
                        list.name,
                    ),
                )
            }
            ThemedIconButton(
                onClick = onMoveDown,
                enabled = index < lastIndex,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("auto_replace_move_down_${list.name}"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ArrowDownward,
                    contentDescription = viewerStringResource(
                        "settings_auto_replace_move_down_cd",
                        "Move %1\$s down",
                        list.name,
                    ),
                )
            }
            ThemedIconButton(
                onClick = onDelete,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("auto_replace_delete_list_${list.name}"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Trash,
                    contentDescription = viewerStringResource(
                        "settings_auto_replace_delete_list_cd",
                        "Delete %1\$s",
                        list.name,
                    ),
                )
            }
        }
    }
}

@Composable
private fun AutoReplaceEntriesCard(
    selectedList: AutoReplaceList,
    onEditEntry: (keyword: String, replacement: String) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val entryList = selectedList.entries.entries.toList()
        if (entryList.isEmpty()) {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                surface = StateBlockSurface.INLINE,
                icon = LinkpointIcons.System.Typography,
                title = viewerStringResource("settings_auto_replace_no_entries_title", "No replacement entries"),
                message = viewerStringResource("settings_auto_replace_no_entries", "No entries yet. Tap Add Entry to create a keyword replacement."),
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(densityTokens.cardPadding)
                    .testTag("auto_replace_entries_empty"),
            )
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                entryList.forEachIndexed { rowIdx, (keyword, replacement) ->
                    if (rowIdx > 0) {
                        ThemedHorizontalDivider()
                    }
                    val rowInteractionSource = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .themedInteractiveState(
                                interactionSource = rowInteractionSource,
                                shape = RectangleShape,
                            )
                            .audioClickable(
                                interactionSource = rowInteractionSource,
                                indication = LocalIndication.current,
                                role = Role.Button,
                            ) {
                                onEditEntry(keyword, replacement)
                            }
                            .padding(
                                start = densityTokens.sectionSpacing,
                                end = densityTokens.microSpacing,
                                top = densityTokens.microSpacing,
                                bottom = densityTokens.microSpacing,
                            )
                            .testTag("auto_replace_entry_row_$keyword"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = keyword,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = LocaleFormatters.directionalArrow(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurfaceVariant,
                        )
                        Text(
                            text = replacement,
                            style = MaterialTheme.typography.bodyLarge,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ThemedIconButton(
                            onClick = { onEditEntry(keyword, replacement) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("auto_replace_edit_entry_$keyword"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Edit,
                                contentDescription = viewerStringResource(
                                    "settings_auto_replace_edit_entry_cd",
                                    "Edit %1\$s",
                                    keyword,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoReplaceDeleteListDialog(
    candidate: AutoReplaceList,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(viewerStringResource("settings_auto_replace_delete_list_title", "Delete Replacement List")) },
        text = {
            Text(
                viewerStringResource(
                    "settings_auto_replace_delete_list_message",
                    "Delete “%1\$s” and all of its entries?",
                    candidate.name,
                ),
            )
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("auto_replace_confirm_delete_list"),
            ) {
                Text(viewerStringResource("settings_auto_replace_delete_confirm", "Delete"))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(viewerStringResource("settings_auto_replace_cancel", "Cancel"))
            }
        },
    )
}

@Composable
private fun NewAutoReplaceListDialog(
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val emptyError = viewerStringResource("settings_auto_replace_list_name_empty_error", "List name cannot be empty.")
    val duplicateError = viewerStringResource("settings_auto_replace_list_name_duplicate_error", "A list with that name already exists.")

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(viewerStringResource("settings_auto_replace_new_list_dialog_title", "New Replacement List")) },
        text = {
            ThemedTextField(
                value = name,
                onValueChange = {
                    name = it
                    errorMsg = null
                },
                label = { Text(viewerStringResource("settings_auto_replace_list_name_label", "List Name")) },
                singleLine = true,
                errorMessage = errorMsg,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("auto_replace_new_list_name_input"),
            )
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmed = name.trim()
                    when {
                        trimmed.isEmpty() -> errorMsg = emptyError
                        existingNames.any { it.equals(trimmed, ignoreCase = true) } -> errorMsg = duplicateError
                        else -> onCreate(trimmed)
                    }
                },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("auto_replace_create_list_confirm"),
            ) {
                Text(viewerStringResource("settings_auto_replace_create", "Create"))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(viewerStringResource("settings_auto_replace_cancel", "Cancel"))
            }
        },
    )
}

@Composable
private fun AutoReplaceEntryEditorDialog(
    request: EntryEditorRequest,
    onDismiss: () -> Unit,
    onSave: (keyword: String, replacement: String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var keyword by rememberSaveable(request) { mutableStateOf(request.initialKeyword) }
    var replacement by rememberSaveable(request) { mutableStateOf(request.initialReplacement) }
    var keywordError by remember { mutableStateOf<String?>(null) }
    var replacementError by remember { mutableStateOf<String?>(null) }

    val keywordEmptyErr = viewerStringResource("settings_auto_replace_keyword_empty_error", "Keyword cannot be empty.")
    val replacementEmptyErr = viewerStringResource("settings_auto_replace_replacement_empty_error", "Replacement text cannot be empty.")

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (request.originalKeyword == null) {
                        ViewerResourceBridge.stringResByName("settings_auto_replace_add_entry_dialog_title", "Add Auto-Replace Entry")
                    } else {
                        ViewerResourceBridge.stringResByName("settings_auto_replace_edit_entry_dialog_title", "Edit Auto-Replace Entry")
                    },
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = keyword,
                    onValueChange = {
                        keyword = it
                        keywordError = null
                    },
                    label = { Text(viewerStringResource("settings_auto_replace_keyword_label", "Keyword")) },
                    singleLine = true,
                    errorMessage = keywordError,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auto_replace_keyword_input"),
                )
                ThemedTextField(
                    value = replacement,
                    onValueChange = {
                        replacement = it
                        replacementError = null
                    },
                    label = { Text(viewerStringResource("settings_auto_replace_replacement_label", "Replacement")) },
                    singleLine = false,
                    maxLines = 3,
                    errorMessage = replacementError,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auto_replace_replacement_input"),
                )
                if (onDelete != null) {
                    ThemedButton(
                        onClick = onDelete,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("auto_replace_delete_entry_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Trash,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.itemSpacing))
                        Text(viewerStringResource("settings_auto_replace_delete_entry", "Delete Entry"))
                    }
                }
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    val cleanKeyword = keyword.trim()
                    if (cleanKeyword.isEmpty()) {
                        keywordError = keywordEmptyErr
                        return@ThemedButton
                    }
                    if (replacement.isEmpty()) {
                        replacementError = replacementEmptyErr
                        return@ThemedButton
                    }
                    onSave(cleanKeyword, replacement)
                },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("auto_replace_save_entry_button"),
            ) {
                Text(viewerStringResource("settings_auto_replace_save", "Save"))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(viewerStringResource("settings_auto_replace_cancel", "Cancel"))
            }
        },
    )
}

private fun formatAutoReplaceImportError(
    ctx: android.content.Context,
    reason: AutoReplaceImportFailureReason,
): String = reason.formatLocalized(ctx)

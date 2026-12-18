package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.chat.AutoReplaceImportError
import app.linkpoint.core.chat.AutoReplaceImportResult
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.AutoReplaceLlsdCodec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentReadResult
import app.linkpoint.viewer.data.SafDocumentReader
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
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
internal fun AutoReplaceSettingsScreen(
    host: ViewerHost,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled by host.chatAutoReplaceEnabled.collectAsState()
    val lists by host.chatAutoReplaceLists.collectAsState()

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
                                    R.plurals.settings_auto_replace_import_success,
                                    parsed.lists.size,
                                    parsed.lists.size,
                                )
                            }

                            is AutoReplaceImportResult.Failure -> {
                                statusIsError = true
                                statusBanner = formatAutoReplaceImportError(ctx, parsed.error, parsed.detail)
                            }
                        }
                    }

                    is SafDocumentReadResult.TooLarge -> {
                        statusIsError = true
                        statusBanner = ctx.getString(R.string.settings_auto_replace_import_too_large)
                    }

                    is SafDocumentReadResult.Unreadable -> {
                        statusIsError = true
                        statusBanner = ctx.getString(
                            R.string.settings_auto_replace_import_read_error,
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
                        statusBanner = ctx.getString(R.string.settings_auto_replace_export_success)
                    },
                    onFailure = { err ->
                        statusIsError = true
                        statusBanner = ctx.getString(
                            R.string.settings_auto_replace_export_failed,
                            err.message ?: err::class.simpleName.orEmpty(),
                        )
                    },
                )
            }
        }
    }

    val cardShape = MaterialTheme.shapes.medium

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("auto_replace_settings_screen"),
        containerColor = cs.surface,
        topBar = {
            Surface(
                color = cs.surfaceContainer,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .defaultMinSize(minHeight = 64.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedIconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("auto_replace_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_auto_replace_back_cd),
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_auto_replace_screen_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Master Toggle Card
            item(key = "master_toggle_card") {
                Surface(
                    shape = cardShape,
                    color = cs.surfaceContainer,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        val enableTitle = stringResource(R.string.settings_auto_replace_enable_title)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = enableTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = cs.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.settings_auto_replace_enable_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        ThemedSwitch(
                            checked = enabled,
                            onCheckedChange = { host.setChatAutoReplaceEnabled(it) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = enableTitle }
                                .testTag("auto_replace_master_switch"),
                        )
                    }
                }
            }

            // 2. Import List / Export List Action Row
            item(key = "import_export_row") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedButton(
                        onClick = {
                            importLauncher.launch(arrayOf("text/xml", "application/xml", "*/*"))
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        shape = cardShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("auto_replace_import_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Upload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_auto_replace_import_list))
                    }
                    ThemedButton(
                        onClick = {
                            exportLauncher.launch(DEFAULT_EXPORT_FILENAME)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        shape = cardShape,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("auto_replace_export_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_auto_replace_export_list))
                    }
                }
            }

            // Optional inline status / validation error banner
            statusBanner?.let { bannerText ->
                item(key = "status_banner") {
                    Surface(
                        shape = cardShape,
                        color = if (statusIsError) cs.errorContainer else cs.primaryContainer,
                        contentColor = if (statusIsError) cs.onErrorContainer else cs.onPrimaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auto_replace_status_banner")
                            .then(
                                if (statusIsError) {
                                    Modifier.linkpointAssertiveAlert()
                                } else {
                                    Modifier.linkpointPoliteStatus(bannerText)
                                },
                            ),
                    ) {
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            // 3. Replacement Lists Section Header
            item(key = "lists_section_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.settings_auto_replace_lists_header),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    ThemedButton(
                        onClick = { showNewListDialog = true },
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("auto_replace_new_list_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.settings_auto_replace_new_list))
                    }
                }
            }

            // 4. Stacked Priority List Cards
            if (lists.isEmpty()) {
                item(key = "lists_empty") {
                    Surface(
                        shape = cardShape,
                        color = cs.surfaceContainer,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_auto_replace_no_lists),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                itemsIndexed(lists, key = { _, item -> "list_${item.name}" }) { index, list ->
                    val isSelected = selectedList?.name == list.name
                    Surface(
                        shape = cardShape,
                        color = cs.surfaceContainer,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) cs.primary else cs.outlineVariant,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { selected = isSelected }
                            .clickable(role = Role.Button) { selectedListName = list.name }
                            .testTag("auto_replace_list_card_${list.name}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = list.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.settings_auto_replace_entry_count,
                                        list.entries.size,
                                        list.entries.size,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            ThemedIconButton(
                                onClick = { host.moveAutoReplaceList(index, -1) },
                                enabled = index > 0,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("auto_replace_move_up_${list.name}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ArrowUpward,
                                    contentDescription = stringResource(
                                        R.string.settings_auto_replace_move_up_cd,
                                        list.name,
                                    ),
                                )
                            }
                            ThemedIconButton(
                                onClick = { host.moveAutoReplaceList(index, +1) },
                                enabled = index < lists.lastIndex,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("auto_replace_move_down_${list.name}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ArrowDownward,
                                    contentDescription = stringResource(
                                        R.string.settings_auto_replace_move_down_cd,
                                        list.name,
                                    ),
                                )
                            }
                            ThemedIconButton(
                                onClick = { deleteCandidateList = list },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("auto_replace_delete_list_${list.name}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = stringResource(
                                        R.string.settings_auto_replace_delete_list_cd,
                                        list.name,
                                    ),
                                )
                            }
                        }
                    }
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
                        Text(
                            text = stringResource(
                                R.string.settings_auto_replace_entries_in_list,
                                selectedList.name,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() },
                        )
                        ThemedButton(
                            onClick = {
                                entryEditorRequest = EntryEditorRequest(listName = selectedList.name)
                            },
                            variant = ThemedButtonVariant.TEXT,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("auto_replace_add_entry_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.settings_auto_replace_add_entry))
                        }
                    }
                }

                item(key = "entries_card_${selectedList.name}") {
                    Surface(
                        shape = cardShape,
                        color = cs.surfaceContainer,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val entryList = selectedList.entries.entries.toList()
                        if (entryList.isEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_auto_replace_no_entries),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        } else {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                entryList.forEachIndexed { rowIdx, (keyword, replacement) ->
                                    if (rowIdx > 0) {
                                        HorizontalDivider(color = cs.outlineVariant)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 56.dp)
                                            .clickable(role = Role.Button) {
                                                entryEditorRequest = EntryEditorRequest(
                                                    listName = selectedList.name,
                                                    originalKeyword = keyword,
                                                    initialKeyword = keyword,
                                                    initialReplacement = replacement,
                                                )
                                            }
                                            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                            .testTag("auto_replace_entry_row_$keyword"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = keyword,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "→",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onSurfaceVariant,
                                        )
                                        Text(
                                            text = replacement,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        ThemedIconButton(
                                            onClick = {
                                                entryEditorRequest = EntryEditorRequest(
                                                    listName = selectedList.name,
                                                    originalKeyword = keyword,
                                                    initialKeyword = keyword,
                                                    initialReplacement = replacement,
                                                )
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("auto_replace_edit_entry_$keyword"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Edit,
                                                contentDescription = stringResource(
                                                    R.string.settings_auto_replace_edit_entry_cd,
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
        ThemedAlertDialog(
            onDismissRequest = { deleteCandidateList = null },
            title = { Text(stringResource(R.string.settings_auto_replace_delete_list_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.settings_auto_replace_delete_list_message,
                        candidate.name,
                    ),
                )
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        host.deleteAutoReplaceList(candidate.name)
                        deleteCandidateList = null
                    },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("auto_replace_confirm_delete_list"),
                ) {
                    Text(stringResource(R.string.settings_auto_replace_delete_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { deleteCandidateList = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_auto_replace_cancel))
                }
            },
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
private fun NewAutoReplaceListDialog(
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val emptyError = stringResource(R.string.settings_auto_replace_list_name_empty_error)
    val duplicateError = stringResource(R.string.settings_auto_replace_list_name_duplicate_error)

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_auto_replace_new_list_dialog_title)) },
        text = {
            ThemedTextField(
                value = name,
                onValueChange = {
                    name = it
                    errorMsg = null
                },
                label = { Text(stringResource(R.string.settings_auto_replace_list_name_label)) },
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
                Text(stringResource(R.string.settings_auto_replace_create))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.settings_auto_replace_cancel))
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

    val keywordEmptyErr = stringResource(R.string.settings_auto_replace_keyword_empty_error)
    val replacementEmptyErr = stringResource(R.string.settings_auto_replace_replacement_empty_error)

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (request.originalKeyword == null) {
                        R.string.settings_auto_replace_add_entry_dialog_title
                    } else {
                        R.string.settings_auto_replace_edit_entry_dialog_title
                    },
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ThemedTextField(
                    value = keyword,
                    onValueChange = {
                        keyword = it
                        keywordError = null
                    },
                    label = { Text(stringResource(R.string.settings_auto_replace_keyword_label)) },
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
                    label = { Text(stringResource(R.string.settings_auto_replace_replacement_label)) },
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
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_auto_replace_delete_entry))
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
                Text(stringResource(R.string.settings_auto_replace_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.settings_auto_replace_cancel))
            }
        },
    )
}

private fun formatAutoReplaceImportError(
    ctx: android.content.Context,
    error: AutoReplaceImportError,
    detail: String?,
): String = when (error) {
    AutoReplaceImportError.EMPTY_INPUT -> ctx.getString(R.string.settings_auto_replace_import_empty)

    AutoReplaceImportError.MALFORMED_XML -> ctx.getString(
        R.string.settings_auto_replace_import_malformed,
        detail ?: "XML error",
    )

    AutoReplaceImportError.INVALID_SCHEMA -> ctx.getString(R.string.settings_auto_replace_import_invalid_schema)

    AutoReplaceImportError.NO_VALID_LISTS -> ctx.getString(R.string.settings_auto_replace_import_no_lists)
}

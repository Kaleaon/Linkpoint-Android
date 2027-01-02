package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ScopedSoundPreviewEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private enum class BlacklistScopeFilter(val subViewId: String) {
    ALL("all"),
    TEMPORARY("temporary"),
    PERMANENT("permanent"),
    ;

    companion object {
        fun fromSubViewId(id: String?): BlacklistScopeFilter = entries.firstOrNull { it.subViewId == id } ?: ALL
    }
}

data class BlacklistDisplayRow(
    val entry: AssetBlacklistEntry,
    val isPermanent: Boolean,
)

fun formatBlacklistTimestamp(
    timestampMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = if (timestampMs <= 0L) {
    "—"
} else {
    runCatching {
        LocaleFormatters.formatLocalizedDateTime(
            timestampMs = timestampMs,
            zoneId = zoneId,
            locale = locale,
        )
    }.getOrDefault("—")
}

/**
 * Firestorm-aligned Asset Blacklist manager wired into [MoreScreens] and the `"blacklist"` panel
 * slot in [app.linkpoint.viewer.layout.LpLayoutModel]. Lets residents inspect, search, filter, and
 * restore temporarily derendered or permanently blacklisted objects, avatars, textures, and sounds.
 */
@Composable
fun AssetBlacklistScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val snapshot by host.assetBlacklist.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val previewingSoundId by host.inventorySoundPreview.playingSoundId.collectAsStateWithLifecycle()
    ScopedSoundPreviewEffect(previewController = host.inventorySoundPreview)
    val scopeFilter = BlacklistScopeFilter.fromSubViewId(subViewSelections[ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST])
    val hostedInShell = LocalShellHostedSubViewKey.current == ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST
    var typeFilter by rememberSaveable { mutableStateOf<AssetBlacklistType?>(null) }
    var search by rememberSaveable { mutableStateOf("") }

    val allRows =
        remember(snapshot) {
            buildList(snapshot.temporaryEntries.size + snapshot.permanentEntries.size) {
                snapshot.temporaryEntries.forEach { add(BlacklistDisplayRow(it, isPermanent = false)) }
                snapshot.permanentEntries.forEach { add(BlacklistDisplayRow(it, isPermanent = true)) }
            }.sortedByDescending { it.entry.timestampMs }
        }

    val context = LocalContext.current
    val snackbarHostState = LocalSnackbarHostState.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val clipLabel = stringResource(ViewerResourceBridge.stringResByName("shell_more_block_uuid_clip_label", "Blocked UUID"))
    val copiedTemplate = stringResource(ViewerResourceBridge.stringResByName("commerce_upload_notice_copied_uuid", "Copied UUID %1\$s to clipboard."))
    val onCopyUuid: (UUID) -> Unit =
        remember(clipboard, snackbarHostState, scope, clipLabel, copiedTemplate) {
            { uuid ->
                val _ = scope.launch {
                    clipboard.setClipEntry(
                        ClipData.newPlainText(clipLabel, uuid.toString()).toClipEntry(),
                    )
                    val _ = snackbarHostState?.showSnackbar(copiedTemplate.format(uuid.toString()))
                }
            }
        }
    var pendingClearTemporary by remember { mutableStateOf(false) }
    var pendingPermanentRestore by remember { mutableStateOf<BlacklistDisplayRow?>(null) }

    fun resolveDisplayName(entry: AssetBlacklistEntry): String {
        val typeLabel = context.getString(entry.type.labelRes())
        return entry.name.ifBlank {
            host.session.knownName(entry.id)?.takeIf { it.isNotBlank() }
                ?: context.getString(FeatureWorldToolsR.string.blacklist_unnamed_entry, typeLabel)
        }
    }

    fun performRestore(
        row: BlacklistDisplayRow,
        displayName: String,
    ) {
        if (row.entry.type == AssetBlacklistType.SOUND && previewingSoundId == row.entry.id) {
            host.inventorySoundPreview.stop()
        }
        val removed = host.removeFromAssetBlacklist(row.entry.id)
        if (removed && snackbarHostState != null) {
            val message = context.getString(FeatureWorldToolsR.string.blacklist_restored_snackbar, displayName)
            val undoLabel = context.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
            val _ = scope.launch {
                val _ = showUndoSnackbar(
                    hostState = snackbarHostState,
                    message = message,
                    undoLabel = undoLabel,
                ) {
                    val _ = host.restoreBlacklistEntry(
                        entry = row.entry,
                        isPermanent = row.isPermanent,
                    )
                }
            }
        }
    }

    val filtered =
        remember(allRows, scopeFilter, typeFilter, search, context) {
            val q = search.trim().lowercase()
            allRows.filter { row ->
                val scopeOk =
                    when (scopeFilter) {
                        BlacklistScopeFilter.ALL -> true
                        BlacklistScopeFilter.TEMPORARY -> !row.isPermanent
                        BlacklistScopeFilter.PERMANENT -> row.isPermanent
                    }
                val typeOk = typeFilter == null || row.entry.type == typeFilter
                val queryOk =
                    q.isEmpty() ||
                        row.entry.name.lowercase().contains(q) ||
                        row.entry.id.toString().lowercase().contains(q) ||
                        row.entry.regionName.lowercase().contains(q) ||
                        context.getString(row.entry.type.labelRes()).lowercase().contains(q)
                scopeOk && typeOk && queryOk
            }
        }

    val density = LocalLinkpointLook.current.densityTokens

    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize(),
        contentModifier = Modifier.testTag("asset_blacklist_screen"),
        contentPadding = PaddingValues(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues().withShellOverlayBottom(),
        ) {
            item(key = "blacklist_header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = density.screenPadding, vertical = density.rowVerticalPadding),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            val temporarySummary =
                                pluralStringResource(
                                    FeatureWorldToolsR.plurals.blacklist_summary_temporary_count,
                                    snapshot.temporaryEntries.size,
                                    snapshot.temporaryEntries.size,
                                )
                            val permanentSummary =
                                pluralStringResource(
                                    ViewerResourceBridge.pluralResByName("blacklist_summary_permanent_count", "%1\$d permanent", "%1\$d permanent"),
                                    snapshot.permanentEntries.size,
                                    snapshot.permanentEntries.size,
                                )
                            Text(
                                text =
                                stringResource(
                                    ViewerResourceBridge.stringResByName("blacklist_summary_counts", "%1\$s · %2\$s"),
                                    temporarySummary,
                                    permanentSummary,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("blacklist_summary_counts"),
                            )
                            Spacer(Modifier.weight(1f))
                            if (snapshot.temporaryEntries.isNotEmpty()) {
                                ThemedButton(
                                    onClick = { pendingClearTemporary = true },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("blacklist_clear_temp_button"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(stringResource(FeatureWorldToolsR.string.blacklist_clear_temporary))
                                }
                            }
                        }
                        if (!hostedInShell) {
                            ThemedFlowActionRow(
                                modifier = Modifier.selectableGroup(),
                                horizontalSpacing = density.listSpacing,
                                verticalSpacing = density.listSpacing,
                            ) {
                                ThemedChip(
                                    selected = scopeFilter == BlacklistScopeFilter.ALL,
                                    onClick = {
                                        host.subViews.select(
                                            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST,
                                            BlacklistScopeFilter.ALL.subViewId,
                                        )
                                    },
                                    label = { Text(stringResource(ViewerResourceBridge.stringResByName("blacklist_filter_all", "All"))) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("blacklist_scope_all"),
                                )
                                ThemedChip(
                                    selected = scopeFilter == BlacklistScopeFilter.TEMPORARY,
                                    onClick = {
                                        host.subViews.select(
                                            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST,
                                            BlacklistScopeFilter.TEMPORARY.subViewId,
                                        )
                                    },
                                    label = { Text(stringResource(FeatureWorldToolsR.string.blacklist_filter_temporary)) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("blacklist_scope_temporary"),
                                )
                                ThemedChip(
                                    selected = scopeFilter == BlacklistScopeFilter.PERMANENT,
                                    onClick = {
                                        host.subViews.select(
                                            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST,
                                            BlacklistScopeFilter.PERMANENT.subViewId,
                                        )
                                    },
                                    label = { Text(stringResource(ViewerResourceBridge.stringResByName("blacklist_filter_permanent", "Permanent"))) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("blacklist_scope_permanent"),
                                )
                            }
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            ThemedChip(
                                selected = typeFilter == null,
                                onClick = { typeFilter = null },
                                label = { Text(stringResource(FeatureWorldToolsR.string.blacklist_type_all)) },
                                modifier = Modifier.testTag("blacklist_type_all"),
                            )
                            for (t in AssetBlacklistType.entries) {
                                ThemedChip(
                                    selected = typeFilter == t,
                                    onClick = { typeFilter = t },
                                    label = { Text(stringResource(t.labelRes())) },
                                    modifier = Modifier.testTag("blacklist_type_${t.wireKey}"),
                                )
                            }
                        }
                        ThemedSearchTextField(
                            value = search,
                            onValueChange = { search = it },
                            label = { Text(stringResource(FeatureWorldToolsR.string.blacklist_search_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("blacklist_search_input"),
                        )
                    }
                    ThemedHorizontalDivider()
                }
            }
            if (filtered.isEmpty()) {
                item(key = "blacklist_empty") {
                    LinkpointStateBlock(
                        message = if (allRows.isEmpty()) {
                            stringResource(FeatureWorldToolsR.string.blacklist_empty)
                        } else {
                            stringResource(FeatureWorldToolsR.string.blacklist_empty_filtered)
                        },
                        scrollable = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = density.sectionSpacing + density.textButtonHorizontalPadding),
                    )
                }
            } else {
                items(
                    filtered,
                    key = { row -> "${if (row.isPermanent) "perm" else "temp"}:${row.entry.id}" },
                ) { row ->
                    val entry = row.entry
                    val displayName = resolveDisplayName(entry)
                    val scopeLabel =
                        if (row.isPermanent) {
                            stringResource(ViewerResourceBridge.stringResByName("blacklist_scope_permanent", "Permanent"))
                        } else {
                            stringResource(ViewerResourceBridge.stringResByName("blacklist_scope_temporary", "Temporary"))
                        }
                    val regionLabel = entry.regionName.ifBlank { "—" }
                    val timeLabel = formatBlacklistTimestamp(entry.timestampMs)
                    val detail = "${stringResource(entry.type.labelRes())} · $scopeLabel · $regionLabel · $timeLabel"
                    SafeListItem(
                        headlineContent = {
                            Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        },
                        bottomContent = {
                            ThemedFlowActionRow(
                                horizontalSpacing = density.listSpacing,
                                verticalSpacing = density.listSpacing,
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (entry.type == AssetBlacklistType.SOUND) {
                                    val isPreviewing = previewingSoundId == entry.id
                                    ThemedButton(
                                        onClick = {
                                            if (isPreviewing) {
                                                host.inventorySoundPreview.stop()
                                            } else {
                                                host.sounds.request(entry.id)
                                                val _ = host.inventorySoundPreview.play(entry.id)
                                            }
                                        },
                                        modifier =
                                        Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag(
                                                if (isPreviewing) {
                                                    "blacklist_stop_sound_${entry.id}"
                                                } else {
                                                    "blacklist_play_sound_${entry.id}"
                                                },
                                            ),
                                        variant =
                                        if (isPreviewing) {
                                            ThemedButtonVariant.PRIMARY
                                        } else {
                                            ThemedButtonVariant.OUTLINED
                                        },
                                        // ui-audio-quiet: sound preview button avoids masking the previewed asset
                                        playInteractionSound = false,
                                    ) {
                                        Icon(
                                            imageVector =
                                            if (isPreviewing) {
                                                LinkpointIcons.Media.Stop
                                            } else {
                                                LinkpointIcons.Media.Play
                                            },
                                            contentDescription = null,
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(
                                            stringResource(
                                                if (isPreviewing) {
                                                    ViewerResourceBridge.stringResByName("blacklist_stop_sound", "Stop")
                                                } else {
                                                    ViewerResourceBridge.stringResByName("blacklist_play_sound", "Play Sound")
                                                },
                                            ),
                                        )
                                    }
                                }
                                ThemedIconButton(
                                    onClick = { onCopyUuid(entry.id) },
                                    modifier =
                                    Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("blacklist_copy_uuid_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Copy,
                                        contentDescription = stringResource(FeatureWorldToolsR.string.blacklist_copy_uuid_cd, displayName),
                                    )
                                }
                                ThemedButton(
                                    onClick = {
                                        if (row.isPermanent) {
                                            pendingPermanentRestore = row
                                        } else {
                                            performRestore(row, displayName)
                                        }
                                    },
                                    modifier =
                                    Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("blacklist_restore_${entry.id}"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(stringResource(ViewerResourceBridge.stringResByName("blacklist_restore", "Restore")))
                                }
                            }
                        },
                    )
                    ThemedHorizontalDivider()
                }
            }
        }
    }

    if (pendingClearTemporary && snapshot.temporaryEntries.isNotEmpty()) {
        val tempCount = snapshot.temporaryEntries.size
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.blacklist_clear_temporary_confirm_title),
            message = pluralStringResource(
                FeatureWorldToolsR.plurals.blacklist_clear_temporary_confirm_message,
                tempCount,
                tempCount,
            ),
            confirmLabel = stringResource(FeatureWorldToolsR.string.blacklist_clear_temporary),
            onConfirm = {
                val clearedEntries = snapshot.temporaryEntries
                pendingClearTemporary = false
                if (host.clearTemporaryDerenders() && clearedEntries.isNotEmpty() && snackbarHostState != null) {
                    val message = context.resources.getQuantityString(
                        FeatureWorldToolsR.plurals.blacklist_clear_temporary_snackbar,
                        clearedEntries.size,
                        clearedEntries.size,
                    )
                    val undoLabel = context.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                    val _ = scope.launch {
                        val _ = showUndoSnackbar(
                            hostState = snackbarHostState,
                            message = message,
                            undoLabel = undoLabel,
                        ) {
                            val _ = host.restoreTemporaryDerenders(clearedEntries)
                        }
                    }
                }
            },
            onDismiss = { pendingClearTemporary = false },
            confirmTestTag = "blacklist_clear_temp_confirm",
            dismissTestTag = "blacklist_clear_temp_dismiss",
        )
    }

    pendingPermanentRestore?.let { pendingRow ->
        val targetName = resolveDisplayName(pendingRow.entry)
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.blacklist_restore_permanent_confirm_title),
            message = stringResource(FeatureWorldToolsR.string.blacklist_restore_permanent_confirm_message, targetName),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("blacklist_restore", "Restore")),
            onConfirm = {
                pendingPermanentRestore = null
                performRestore(pendingRow, targetName)
            },
            onDismiss = { pendingPermanentRestore = null },
            confirmTestTag = "blacklist_restore_permanent_confirm",
            dismissTestTag = "blacklist_restore_permanent_dismiss",
        )
    }
}

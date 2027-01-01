package app.linkpoint.viewer.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.scene.LocalMeshBudgetExceededException
import app.linkpoint.core.scene.LocalMeshEntry
import app.linkpoint.core.scene.LocalMeshObjectBinding
import app.linkpoint.core.scene.LocalMeshObjectRestore
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafReadGrantOwnership
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UNDO_SNACKBAR_TIMEOUT_MS
import app.linkpoint.viewer.ui.components.resolveUndoSnackbarTimeoutMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/** Target category for applying a client-only Local Mesh override. */
enum class LocalMeshTargetMode {
    SELECTED_PRIM,
    WORN_ATTACHMENT,
}

/** Display descriptor for a prim or worn attachment target in [LocalMeshManagerSheet]. */
data class LocalMeshTargetOption(
    val localId: Long,
    val displayName: String,
    val subtitle: String? = null,
)

private data class LocalMeshSafSnapshot(
    val lastModifiedMs: Long,
    val sizeBytes: Long,
)

private data class PendingLodPickRequest(
    val localMeshId: UUID,
    val tier: MeshLodTier,
) {
    fun encode(): String = "$localMeshId|${tier.name}"

    companion object {
        fun decode(raw: String?): PendingLodPickRequest? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split('|')
            if (parts.size != 2) return null
            val id = runCatching { UUID.fromString(parts[0]) }.getOrNull() ?: return null
            val tier = MeshLodTier.entries.firstOrNull { it.name == parts[1] } ?: return null
            return PendingLodPickRequest(localMeshId = id, tier = tier)
        }
    }
}

private data class PendingMeshRemoval(
    val entry: LocalMeshEntry,
    val restores: List<LocalMeshObjectRestore>,
)

const val LOCAL_MESH_AUTO_RELOAD_POLL_MS: Long = 2_500L
const val LOCAL_MESH_MAX_FILE_BYTES: Long = 32L * 1024L * 1024L

fun resolveLocalMeshMaxFileBytes(maxTotalBytes: Long): Long = maxTotalBytes.coerceIn(1L, LOCAL_MESH_MAX_FILE_BYTES)

/** Typed outcome of reading a local mesh document from SAF with a tier-aware byte ceiling. */
sealed interface SafMeshReadResult {
    class Success(
        val displayName: String,
        val bytes: ByteArray,
    ) : SafMeshReadResult

    data class FileTooLarge(
        val maxBytes: Long,
        val reportedSizeBytes: Long? = null,
    ) : SafMeshReadResult

    data object Unreadable : SafMeshReadResult
}

/**
 * Host-backed Firestorm-parity Local Mesh Manager sheet (`L$0` zero-cost local preview for `.dae`,
 * `.gltf`, and `.glb` meshes on live prims and rigged attachments).
 */
@Composable
fun LocalMeshManagerSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    initialTargetMode: LocalMeshTargetMode = LocalMeshTargetMode.SELECTED_PRIM,
    initialTargetLocalId: Long? = null,
    selectedPrimOption: LocalMeshTargetOption? = null,
    undoTimeoutMs: Long = UNDO_SNACKBAR_TIMEOUT_MS,
) {
    val ctx = LocalContext.current
    val entries by host.session.localMeshes.activeEntries.collectAsStateWithLifecycle()
    val bindingsList by host.session.localMeshes.activeBindings.collectAsStateWithLifecycle()
    val bindings = remember(bindingsList) { bindingsList.associateBy { it.localId } }
    val objectProps by host.session.objectProperties.collectAsStateWithLifecycle()
    val selfId = host.session.selfId

    val resolvedSelectedPrim = remember(selectedPrimOption, initialTargetLocalId, bindingsList, objectProps) {
        if (selectedPrimOption != null) {
            selectedPrimOption
        } else if (initialTargetMode == LocalMeshTargetMode.SELECTED_PRIM && initialTargetLocalId != null) {
            val obj = host.session.scene.get(initialTargetLocalId)
            val name = obj?.fullId?.let { objectProps[it]?.name }?.takeIf { it.isNotBlank() }
                ?: ctx.getString(BuildStudioR.string.world_local_mesh_unnamed_prim, initialTargetLocalId.toString())
            LocalMeshTargetOption(
                localId = initialTargetLocalId,
                displayName = name,
            )
        } else {
            null
        }
    }

    val wornAttachments = remember(bindingsList, objectProps, selfId) {
        val selfAvatar = if (selfId != null) {
            host.session.scene.findByFullId(selfId)?.takeIf { it.isAvatar }
        } else {
            null
        }
        if (selfAvatar == null) {
            emptyList()
        } else {
            val roots = LinkedHashMap<Long, LocalMeshTargetOption>()
            for (obj in host.session.scene.bodyAttachmentsOf(selfAvatar.localId)) {
                if (obj.isAvatar) continue
                val root = host.session.scene.attachmentRoot(obj) ?: obj
                if (root.parentId != selfAvatar.localId) continue
                if (AttachmentPoints.isHud(root.attachmentPoint)) continue
                if (root.localId in roots) continue
                val name = root.fullId?.let { objectProps[it]?.name }?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(BuildStudioR.string.world_local_mesh_unnamed_attachment, root.localId.toString())
                val pointLabel = if (root.attachmentPoint > 0) {
                    attachmentPointLabel(context = ctx, pointId = root.attachmentPoint)
                } else {
                    null
                }
                roots[root.localId] = LocalMeshTargetOption(
                    localId = root.localId,
                    displayName = name,
                    subtitle = pointLabel,
                )
            }
            roots.values.toList()
        }
    }

    LocalMeshManagerSheet(
        entries = entries,
        bindings = bindings,
        selectedPrim = resolvedSelectedPrim,
        wornAttachments = wornAttachments,
        initialTargetMode = initialTargetMode,
        initialAttachmentLocalId = if (initialTargetMode == LocalMeshTargetMode.WORN_ATTACHMENT) {
            initialTargetLocalId
        } else {
            null
        },
        onAddMesh = { displayName, fileName, bytes, uriString, _ ->
            host.localMeshController.registerLocalMesh(
                displayName = displayName,
                sourceBytes = bytes,
                sourceFileName = fileName,
                sourceUriString = uriString,
            )
        },
        onReloadMesh = { meshId, fileName, bytes, uri, expectedVersion ->
            host.localMeshController.reloadLocalMesh(
                localMeshId = meshId,
                sourceBytes = bytes,
                sourceFileName = fileName,
                sourceUri = uri,
                expectedContentVersion = expectedVersion,
            )
        },
        onAssignLod = { meshId, tier, fileName, bytes, uri ->
            host.localMeshController.assignLocalMeshLod(
                localMeshId = meshId,
                tier = tier,
                lodFileName = fileName,
                lodBytes = bytes,
                lodUri = uri,
            )
        },
        onApplyMesh = { targetLocalId, meshId ->
            host.localMeshController.applyLocalMeshOverride(
                localId = targetLocalId,
                localMeshId = meshId,
            )
        },
        onClearTargetOverride = { targetLocalId ->
            host.localMeshController.clearLocalMeshOverride(targetLocalId)
        },
        onRezPlaceholder = { meshId ->
            host.localMeshController.rezLocalMeshPlaceholder(meshId)
        },
        onRemoveMesh = { meshId ->
            host.localMeshController.removeLocalMesh(meshId)
        },
        onFinalizeRemoveMesh = { sourceUri ->
            host.localMeshController.finalizeLocalMeshRemoval(sourceUri)
        },
        onUndoRemoveMesh = { entry, restores ->
            val _ = host.localMeshController.undoRemoveLocalMesh(entry, restores)
        },
        onPromoteToUpload = { meshId ->
            if (host.localMeshController.promoteLocalMeshToUpload(meshId)) {
                onDismiss()
            }
        },
        onDismiss = onDismiss,
        maxFileBytesProvider = { resolveLocalMeshMaxFileBytes(host.session.localMeshes.maxTotalBytes) },
        undoTimeoutMs = undoTimeoutMs,
    )
}

/**
 * Pure state-driven Firestorm-parity Local Mesh Manager bottom sheet matching the approved design.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalMeshManagerSheet(
    entries: List<LocalMeshEntry>,
    bindings: Map<Long, LocalMeshObjectBinding>,
    selectedPrim: LocalMeshTargetOption?,
    wornAttachments: List<LocalMeshTargetOption>,
    initialTargetMode: LocalMeshTargetMode = LocalMeshTargetMode.SELECTED_PRIM,
    initialAttachmentLocalId: Long? = null,
    onAddMesh: suspend (displayName: String, fileName: String, bytes: ByteArray, uriString: String?, autoReload: Boolean) -> LocalMeshEntry,
    onReloadMesh: suspend (meshId: UUID, fileName: String, bytes: ByteArray, uriString: String?, expectedVersion: Long?) -> LocalMeshEntry?,
    onAssignLod: suspend (meshId: UUID, tier: MeshLodTier, fileName: String, bytes: ByteArray, uriString: String?) -> LocalMeshEntry?,
    onApplyMesh: (targetLocalId: Long, meshId: UUID) -> Boolean,
    onClearTargetOverride: (targetLocalId: Long) -> Boolean,
    onRezPlaceholder: (meshId: UUID) -> Long?,
    onRemoveMesh: (meshId: UUID) -> List<LocalMeshObjectRestore>,
    onFinalizeRemoveMesh: (sourceUri: String?) -> Unit = {},
    onUndoRemoveMesh: suspend (entry: LocalMeshEntry, restores: List<LocalMeshObjectRestore>) -> Unit,
    onPromoteToUpload: (meshId: UUID) -> Unit,
    onDismiss: () -> Unit,
    maxFileBytesProvider: () -> Long = { LOCAL_MESH_MAX_FILE_BYTES },
    initialAutoReloadEnabled: Boolean = false,
    autoReloadPollMs: Long = LOCAL_MESH_AUTO_RELOAD_POLL_MS,
    undoTimeoutMs: Long = UNDO_SNACKBAR_TIMEOUT_MS,
    onRequestAddMeshOverride: (() -> Unit)? = null,
    onRequestLodPickOverride: ((UUID, MeshLodTier) -> Unit)? = null,
    onRequestReloadPickOverride: ((LocalMeshEntry) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val accessibilityManager = LocalAccessibilityManager.current

    var targetMode by remember(initialTargetMode) { mutableStateOf(initialTargetMode) }
    var selectedAttachmentLocalId by remember(initialAttachmentLocalId, wornAttachments) {
        mutableStateOf(
            initialAttachmentLocalId?.takeIf { id -> wornAttachments.any { it.localId == id } }
                ?: wornAttachments.firstOrNull()?.localId,
        )
    }
    var autoReloadEnabled by remember { mutableStateOf(initialAutoReloadEnabled) }
    var isBusy by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var pendingRemoval by remember { mutableStateOf<PendingMeshRemoval?>(null) }
    var pendingRemovalJob by remember { mutableStateOf<Job?>(null) }
    val safSnapshots = remember { HashMap<UUID, LocalMeshSafSnapshot>() }

    val activeTarget: LocalMeshTargetOption? = when (targetMode) {
        LocalMeshTargetMode.SELECTED_PRIM -> selectedPrim

        LocalMeshTargetMode.WORN_ATTACHMENT -> wornAttachments.firstOrNull { it.localId == selectedAttachmentLocalId }
            ?: wornAttachments.firstOrNull()
    }
    val activeBinding = activeTarget?.let { bindings[it.localId] }

    val currentOnFinalizeRemoveMesh by rememberUpdatedState(onFinalizeRemoveMesh)

    DisposableEffect(Unit) {
        onDispose {
            pendingRemovalJob?.cancel()
            pendingRemovalJob = null
            val remaining = pendingRemoval
            pendingRemoval = null
            if (remaining != null) {
                currentOnFinalizeRemoveMesh(remaining.entry.sourceUri)
            }
        }
    }

    // Lifecycle-aware bounded SAF Auto-Reload polling on Dispatchers.IO while sheet is STARTED.
    val latestEntries by rememberUpdatedState(entries)
    val latestReloadMesh by rememberUpdatedState(onReloadMesh)
    val latestMaxFileBytesProvider by rememberUpdatedState(maxFileBytesProvider)
    LaunchedEffect(autoReloadEnabled, lifecycleOwner, isBusy) {
        if (!autoReloadEnabled || isBusy) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(autoReloadPollMs.coerceAtLeast(500L))
                for (entry in latestEntries) {
                    val uriStr = entry.sourceUri ?: continue
                    val uri = runCatching { uriStr.toUri() }.getOrNull() ?: continue
                    val snapshot = withContext(Dispatchers.IO) {
                        querySafSnapshot(ctx.contentResolver, uri)
                    } ?: continue
                    val previous = safSnapshots[entry.id]
                    if (previous == null) {
                        safSnapshots[entry.id] = snapshot
                        continue
                    }
                    if (snapshot != previous) {
                        val maxFileBytes = latestMaxFileBytesProvider()
                        val read = withContext(Dispatchers.IO) {
                            readSafMeshBytes(ctx, uri, maxFileBytes)
                        }
                        when (read) {
                            is SafMeshReadResult.Success -> {
                                try {
                                    val updated = withContext(Dispatchers.Default) {
                                        latestReloadMesh(
                                            entry.id,
                                            read.displayName,
                                            read.bytes,
                                            uriStr,
                                            entry.contentVersion,
                                        )
                                    }
                                    if (updated != null) {
                                        safSnapshots[entry.id] = snapshot
                                        statusError = null
                                        statusNotice = ctx.getString(
                                            BuildStudioR.string.world_local_mesh_auto_reloaded_status,
                                            updated.displayName,
                                        )
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: LocalMeshBudgetExceededException) {
                                    safSnapshots[entry.id] = snapshot
                                    statusError = formatLocalMeshTooLargeError(ctx, e.maxBytes)
                                } catch (_: Exception) {
                                    safSnapshots[entry.id] = snapshot
                                    statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
                                }
                            }

                            is SafMeshReadResult.FileTooLarge -> {
                                // Record snapshot to avoid tight retry loops while reporting the size limit.
                                safSnapshots[entry.id] = snapshot
                                statusError = formatLocalMeshTooLargeError(ctx, read.maxBytes)
                            }

                            SafMeshReadResult.Unreadable -> {
                                // Preserve one attempt per unchanged unreadable snapshot.
                                safSnapshots[entry.id] = snapshot
                            }
                        }
                    }
                }
            }
        }
    }

    val addMeshPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || isBusy) return@rememberLauncherForActivityResult
        isBusy = true
        statusError = null
        scope.launch {
            try {
                val maxFileBytes = maxFileBytesProvider()
                val read = withContext(Dispatchers.IO) { readSafMeshBytes(ctx, uri, maxFileBytes) }
                val picked = when (read) {
                    is SafMeshReadResult.Success -> read

                    is SafMeshReadResult.FileTooLarge -> {
                        statusError = formatLocalMeshTooLargeError(ctx, read.maxBytes)
                        return@launch
                    }

                    SafMeshReadResult.Unreadable -> {
                        statusError = ctx.getString(ViewerResourceBridge.stringResByName("world_local_mesh_load_failed", "Could not read the selected mesh file."))
                        return@launch
                    }
                }
                val pickedName = picked.displayName
                val bytes = picked.bytes
                val displayName = pickedName.substringBeforeLast('.').ifBlank { pickedName }
                val uriStr = uri.toString()
                val registered = withContext(Dispatchers.Default) {
                    onAddMesh(displayName, pickedName, bytes, uriStr, autoReloadEnabled)
                }
                withContext(Dispatchers.IO) {
                    tryTakePersistableReadPermission(ctx.contentResolver, uri)
                    querySafSnapshot(ctx.contentResolver, uri)
                }?.let { safSnapshots[registered.id] = it }
                statusNotice = ctx.getString(BuildStudioR.string.world_local_mesh_added_status, registered.displayName)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: LocalMeshBudgetExceededException) {
                statusError = formatLocalMeshTooLargeError(ctx, e.maxBytes)
            } catch (_: Exception) {
                statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
            } finally {
                isBusy = false
            }
        }
    }

    val lodSlotPicker = rememberSafPendingOpenDocumentLauncher { uri, target ->
        val req = PendingLodPickRequest.decode(target)
        if (uri == null || req == null || isBusy) return@rememberSafPendingOpenDocumentLauncher
        isBusy = true
        statusError = null
        val _ = scope.launch {
            try {
                val maxFileBytes = maxFileBytesProvider()
                val read = withContext(Dispatchers.IO) { readSafMeshBytes(ctx, uri, maxFileBytes) }
                val picked = when (read) {
                    is SafMeshReadResult.Success -> read

                    is SafMeshReadResult.FileTooLarge -> {
                        statusError = formatLocalMeshTooLargeError(ctx, read.maxBytes)
                        return@launch
                    }

                    SafMeshReadResult.Unreadable -> {
                        statusError = ctx.getString(ViewerResourceBridge.stringResByName("world_local_mesh_load_failed", "Could not read the selected mesh file."))
                        return@launch
                    }
                }
                val pickedName = picked.displayName
                val bytes = picked.bytes
                val updated = withContext(Dispatchers.Default) {
                    onAssignLod(req.localMeshId, req.tier, pickedName, bytes, uri.toString())
                }
                if (updated != null) {
                    if (req.tier == MeshLodTier.HIGH) {
                        val _ = safSnapshots.remove(updated.id)
                        withContext(Dispatchers.IO) {
                            tryTakePersistableReadPermission(ctx.contentResolver, uri)
                            querySafSnapshot(ctx.contentResolver, uri)
                        }?.let { safSnapshots[updated.id] = it }
                    }
                    statusNotice = ctx.getString(
                        BuildStudioR.string.world_local_mesh_lod_assigned_status,
                        lodTierShortLabel(ctx, req.tier),
                        pickedName,
                    )
                } else {
                    statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: LocalMeshBudgetExceededException) {
                statusError = formatLocalMeshTooLargeError(ctx, e.maxBytes)
            } catch (_: Exception) {
                statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
            } finally {
                isBusy = false
            }
        }
    }

    val reloadFilePicker = rememberSafPendingOpenDocumentLauncher { uri, target ->
        val targetId = target?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val targetEntry = targetId?.let { id -> latestEntries.firstOrNull { it.id == id } }
        if (uri == null || targetEntry == null || isBusy) return@rememberSafPendingOpenDocumentLauncher
        isBusy = true
        statusError = null
        val _ = scope.launch {
            try {
                val maxFileBytes = maxFileBytesProvider()
                val read = withContext(Dispatchers.IO) { readSafMeshBytes(ctx, uri, maxFileBytes) }
                val picked = when (read) {
                    is SafMeshReadResult.Success -> read

                    is SafMeshReadResult.FileTooLarge -> {
                        statusError = formatLocalMeshTooLargeError(ctx, read.maxBytes)
                        return@launch
                    }

                    SafMeshReadResult.Unreadable -> {
                        statusError = ctx.getString(ViewerResourceBridge.stringResByName("world_local_mesh_load_failed", "Could not read the selected mesh file."))
                        return@launch
                    }
                }
                val pickedName = picked.displayName
                val bytes = picked.bytes
                val uriStr = uri.toString()
                val updated = withContext(Dispatchers.Default) {
                    onReloadMesh(targetEntry.id, pickedName, bytes, uriStr, null)
                }
                if (updated != null) {
                    val _ = safSnapshots.remove(updated.id)
                    withContext(Dispatchers.IO) {
                        tryTakePersistableReadPermission(ctx.contentResolver, uri)
                        querySafSnapshot(ctx.contentResolver, uri)
                    }?.let { safSnapshots[updated.id] = it }
                    statusNotice = ctx.getString(BuildStudioR.string.world_local_mesh_reloaded_status, updated.displayName)
                } else {
                    statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: LocalMeshBudgetExceededException) {
                statusError = formatLocalMeshTooLargeError(ctx, e.maxBytes)
            } catch (_: Exception) {
                statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
            } finally {
                isBusy = false
            }
        }
    }

    fun triggerReload(entry: LocalMeshEntry) {
        if (onRequestReloadPickOverride != null) {
            onRequestReloadPickOverride(entry)
            return
        }
        val uriStr = entry.sourceUri
        if (!uriStr.isNullOrBlank()) {
            val uri = runCatching { uriStr.toUri() }.getOrNull()
            if (uri != null) {
                isBusy = true
                statusError = null
                scope.launch {
                    try {
                        val maxFileBytes = maxFileBytesProvider()
                        val read = withContext(Dispatchers.IO) { readSafMeshBytes(ctx, uri, maxFileBytes) }
                        val picked = when (read) {
                            is SafMeshReadResult.Success -> read

                            is SafMeshReadResult.FileTooLarge -> {
                                statusError = formatLocalMeshTooLargeError(ctx, read.maxBytes)
                                return@launch
                            }

                            SafMeshReadResult.Unreadable -> {
                                isBusy = false
                                val _ = reloadFilePicker.launch(
                                    mimeTypes = arrayOf("*/*"),
                                    target = entry.id.toString(),
                                ) {
                                    statusError = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                                }
                                return@launch
                            }
                        }
                        val pickedName = picked.displayName
                        val bytes = picked.bytes
                        val updated = withContext(Dispatchers.Default) {
                            onReloadMesh(entry.id, pickedName, bytes, uriStr, null)
                        }
                        if (updated != null) {
                            withContext(Dispatchers.IO) {
                                querySafSnapshot(ctx.contentResolver, uri)
                            }?.let { safSnapshots[updated.id] = it }
                            statusNotice = ctx.getString(BuildStudioR.string.world_local_mesh_reloaded_status, updated.displayName)
                        } else {
                            statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: LocalMeshBudgetExceededException) {
                        statusError = formatLocalMeshTooLargeError(ctx, e.maxBytes)
                    } catch (_: Exception) {
                        statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
                    } finally {
                        isBusy = false
                    }
                }
                return
            }
        }
        val _ = reloadFilePicker.launch(
            mimeTypes = arrayOf("*/*"),
            target = entry.id.toString(),
        ) {
            statusError = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
        }
    }

    fun handleRemove(entry: LocalMeshEntry) {
        pendingRemovalJob?.cancel()
        pendingRemovalJob = null
        val superseded = pendingRemoval
        pendingRemoval = null
        if (superseded != null) {
            currentOnFinalizeRemoveMesh(superseded.entry.sourceUri)
        }
        val restores = onRemoveMesh(entry.id)
        val _ = safSnapshots.remove(entry.id)
        pendingRemoval = PendingMeshRemoval(entry = entry, restores = restores)
        statusNotice = null
        val effectiveTimeoutMs = resolveUndoSnackbarTimeoutMs(
            baseTimeoutMs = undoTimeoutMs,
            composeAccessibilityManager = accessibilityManager,
        )
        pendingRemovalJob = scope.launch {
            delay(effectiveTimeoutMs)
            val expired = pendingRemoval
            pendingRemoval = null
            pendingRemovalJob = null
            if (expired != null) {
                currentOnFinalizeRemoveMesh(expired.entry.sourceUri)
            }
        }
    }

    fun handleUndoRemove() {
        val pending = pendingRemoval ?: return
        pendingRemovalJob?.cancel()
        pendingRemovalJob = null
        pendingRemoval = null
        scope.launch {
            try {
                withContext(Dispatchers.Default) {
                    onUndoRemoveMesh(pending.entry, pending.restores)
                }
                statusError = null
                statusNotice = ctx.getString(BuildStudioR.string.world_local_mesh_restored_status, pending.entry.displayName)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: LocalMeshBudgetExceededException) {
                statusError = formatLocalMeshTooLargeError(ctx, e.maxBytes)
            } catch (_: Exception) {
                statusError = ctx.getString(BuildStudioR.string.world_local_mesh_parse_failed)
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetTitle = stringResource(BuildStudioR.string.world_local_mesh_title)
    val density = LocalLinkpointLook.current.densityTokens

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = sheetTitle,
        sheetState = sheetState,
        accentColor = cs.primary,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 260.dp,
        playTransitionSound = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("local_mesh_manager_sheet"),
        footer = {
            // Footer: Rez Placeholder | Clear | Close
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
            ) {
                val primaryEntryForRez = activeBinding?.let { b ->
                    entries.firstOrNull { it.id == b.localMeshId }
                } ?: entries.firstOrNull()
                ThemedButton(
                    onClick = {
                        val mesh = primaryEntryForRez ?: return@ThemedButton
                        val rezzedId = onRezPlaceholder(mesh.id)
                        if (rezzedId != null) {
                            statusError = null
                            statusNotice = ctx.getString(
                                BuildStudioR.string.world_local_mesh_rezzed_status,
                                mesh.displayName,
                            )
                        } else {
                            statusError = ctx.getString(BuildStudioR.string.world_local_mesh_rez_failed)
                        }
                    },
                    enabled = primaryEntryForRez != null && !isBusy,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("local_mesh_rez_placeholder_button"),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_local_mesh_rez_placeholder_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                ThemedButton(
                    onClick = {
                        val target = activeTarget ?: return@ThemedButton
                        if (onClearTargetOverride(target.localId)) {
                            statusError = null
                            statusNotice = ctx.getString(BuildStudioR.string.world_local_mesh_cleared_status)
                        }
                    },
                    enabled = activeTarget != null && activeBinding != null && !isBusy,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("local_mesh_clear_button"),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_local_mesh_clear_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("local_mesh_close_button"),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_local_mesh_close_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.itemSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            // Live target caption
            val targetCaption = when {
                activeTarget != null && !activeTarget.subtitle.isNullOrBlank() -> stringResource(BuildStudioR.string.world_local_mesh_target_caption_with_point, activeTarget.displayName, activeTarget.subtitle)

                activeTarget != null -> stringResource(BuildStudioR.string.world_local_mesh_target_caption, activeTarget.displayName, activeTarget.localId.toString())

                targetMode == LocalMeshTargetMode.WORN_ATTACHMENT ->
                    stringResource(BuildStudioR.string.world_local_mesh_target_no_attachments)

                else -> stringResource(BuildStudioR.string.world_local_mesh_target_no_prim)
            }

            val headerChrome: @Composable () -> Unit = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                        Text(
                            text = sheetTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            modifier = Modifier.testTag("local_mesh_title"),
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_local_mesh_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }

                    // Two-segment target bar: Selected Prim | Worn Attachment
                    AdaptiveActionButtonGroup(
                        modifier = Modifier.selectableGroup(),
                        horizontalSpacing = density.itemSpacing,
                        verticalSpacing = density.itemSpacing,
                    ) { itemModifier ->
                        ThemedChip(
                            selected = targetMode == LocalMeshTargetMode.SELECTED_PRIM,
                            onClick = { targetMode = LocalMeshTargetMode.SELECTED_PRIM },
                            label = {
                                Text(
                                    text = stringResource(BuildStudioR.string.world_local_mesh_target_selected_prim),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = itemModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("local_mesh_tab_selected_prim"),
                        )
                        ThemedChip(
                            selected = targetMode == LocalMeshTargetMode.WORN_ATTACHMENT,
                            onClick = { targetMode = LocalMeshTargetMode.WORN_ATTACHMENT },
                            label = {
                                Text(
                                    text = stringResource(BuildStudioR.string.world_local_mesh_target_worn_attachment),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = itemModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("local_mesh_tab_worn_attachment"),
                        )
                    }

                    if (targetMode == LocalMeshTargetMode.WORN_ATTACHMENT && wornAttachments.size > 1) {
                        LinkpointHorizontalScrollStrip(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        ) {
                            for (attachment in wornAttachments) {
                                ThemedChip(
                                    selected = attachment.localId == activeTarget?.localId,
                                    onClick = { selectedAttachmentLocalId = attachment.localId },
                                    label = {
                                        Text(
                                            text = attachment.displayName,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("local_mesh_attachment_chip_${attachment.localId}"),
                                )
                            }
                        }
                    }

                    Text(
                        text = targetCaption,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (activeTarget != null) contentCs.primary else contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("local_mesh_target_caption"),
                    )

                    // Action bar: + Add Mesh + Auto-Reload switch
                    val stackActionRow = currentEffectiveFontScale() >= 1.5f
                    if (stackActionRow) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            ThemedButton(
                                onClick = {
                                    if (onRequestAddMeshOverride != null) {
                                        onRequestAddMeshOverride()
                                    } else {
                                        val _ = addMeshPicker.safeLaunch(arrayOf("*/*")) {
                                            statusError = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                                        }
                                    }
                                },
                                enabled = !isBusy,
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("local_mesh_add_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                                Text(
                                    text = stringResource(BuildStudioR.string.world_local_mesh_add_action),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedSwitchRow(
                                title = stringResource(BuildStudioR.string.world_local_mesh_auto_reload_label),
                                checked = autoReloadEnabled,
                                onCheckedChange = { autoReloadEnabled = it },
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("local_mesh_auto_reload_switch"),
                            )
                        }
                    } else {
                        AdaptiveCompactActionRow(
                            spacing = density.listSpacing,
                            primaryAction = { actionModifier ->
                                ThemedButton(
                                    onClick = {
                                        if (onRequestAddMeshOverride != null) {
                                            onRequestAddMeshOverride()
                                        } else {
                                            val _ = addMeshPicker.safeLaunch(arrayOf("*/*")) {
                                                statusError = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                                            }
                                        }
                                    },
                                    enabled = !isBusy,
                                    variant = ThemedButtonVariant.PRIMARY,
                                    modifier = actionModifier.testTag("local_mesh_add_button"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                                    Text(
                                        text = stringResource(BuildStudioR.string.world_local_mesh_add_action),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            secondaryAction = { switchModifier ->
                                ThemedSwitchRow(
                                    title = stringResource(BuildStudioR.string.world_local_mesh_auto_reload_label),
                                    checked = autoReloadEnabled,
                                    onCheckedChange = { autoReloadEnabled = it },
                                    modifier = switchModifier.testTag("local_mesh_auto_reload_switch"),
                                )
                            },
                        )
                    }

                    statusError?.let { err ->
                        ThemedInlineStatusBanner(
                            message = err,
                            tone = StatusBadgeTone.ERROR,
                            icon = null,
                            liveRegionAnnouncement = err,
                            modifier = Modifier.testTag("local_mesh_error_banner"),
                        )
                    }

                    statusNotice?.let { notice ->
                        ThemedInlineStatusBanner(
                            message = notice,
                            tone = StatusBadgeTone.NEUTRAL,
                            icon = null,
                            liveRegionAnnouncement = notice,
                            modifier = Modifier.testTag("local_mesh_status_banner"),
                        )
                    }

                    pendingRemoval?.let { pending ->
                        ThemedInlineStatusBanner(
                            message = stringResource(BuildStudioR.string.world_local_mesh_removed_status, pending.entry.displayName),
                            tone = StatusBadgeTone.NEUTRAL,
                            icon = null,
                            liveRegionMode = null,
                            modifier = Modifier.testTag("local_mesh_undo_banner"),
                            trailingAction = {
                                ThemedButton(
                                    onClick = ::handleUndoRemove,
                                    variant = ThemedButtonVariant.TEXT,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("local_mesh_undo_button"),
                                ) {
                                    Text(text = stringResource(BuildStudioR.string.world_local_mesh_undo_action))
                                }
                            },
                        )
                    }
                }
            }

            val latestHeaderChrome by rememberUpdatedState(headerChrome)
            val movableHeaderChrome = remember {
                movableContentOf { latestHeaderChrome() }
            }

            if (unifiedScroll) {
                movableHeaderChrome()
            }

            // Scrollable list of registered Local Meshes (with header chrome scrolled inside the
            // list whenever unified sheet scroll is inactive so 533dp viewports never starve the
            // list viewport).
            val headerExtraBottomSpace = (density.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveSheetListHeight(
                        columnScope = this,
                        phoneMinHeight = if (unifiedScroll) 140.dp else 200.dp,
                        phoneMaxHeight = if (unifiedScroll) 360.dp else 640.dp,
                        useWeightOnBottomSheet = true,
                    )
                    .testTag("local_mesh_list"),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                if (!unifiedScroll) {
                    item(key = "local_mesh_header_chrome") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = headerExtraBottomSpace),
                        ) {
                            movableHeaderChrome()
                        }
                    }
                }
                if (entries.isEmpty()) {
                    item(key = "empty_state") {
                        ThemedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("local_mesh_empty_state"),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Inventory.Object,
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                    modifier = Modifier.size(32.dp),
                                )
                                Text(
                                    text = stringResource(BuildStudioR.string.world_local_mesh_empty_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = contentCs.onSurface,
                                )
                                Text(
                                    text = stringResource(BuildStudioR.string.world_local_mesh_empty_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    items(entries, key = { it.id.toString() }) { entry ->
                        val isBoundToActiveTarget = activeBinding?.localMeshId == entry.id
                        LocalMeshEntryCard(
                            entry = entry,
                            isActiveOnTarget = isBoundToActiveTarget,
                            canApply = activeTarget != null && !isBusy,
                            isBusy = isBusy,
                            onSelectLodSlot = { tier ->
                                if (onRequestLodPickOverride != null) {
                                    onRequestLodPickOverride(entry.id, tier)
                                } else {
                                    val _ = lodSlotPicker.launch(
                                        mimeTypes = arrayOf("*/*"),
                                        target = PendingLodPickRequest(entry.id, tier).encode(),
                                    ) {
                                        statusError = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                                    }
                                }
                            },
                            onApply = {
                                val target = activeTarget ?: return@LocalMeshEntryCard
                                if (onApplyMesh(target.localId, entry.id)) {
                                    statusError = null
                                    statusNotice = ctx.getString(
                                        BuildStudioR.string.world_local_mesh_applied_status,
                                        entry.displayName,
                                    )
                                } else {
                                    statusError = ctx.getString(BuildStudioR.string.world_local_mesh_apply_failed)
                                }
                            },
                            onReload = { triggerReload(entry) },
                            onUpload = { onPromoteToUpload(entry.id) },
                            onRemove = { handleRemove(entry) },
                            badgeShape = look.tileShape,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalMeshEntryCard(
    entry: LocalMeshEntry,
    isActiveOnTarget: Boolean,
    canApply: Boolean,
    isBusy: Boolean,
    onSelectLodSlot: (MeshLodTier) -> Unit,
    onApply: () -> Unit,
    onReload: () -> Unit,
    onUpload: () -> Unit,
    onRemove: () -> Unit,
    badgeShape: androidx.compose.ui.graphics.Shape,
) {
    val ctx = LocalContext.current
    val density = LocalLinkpointLook.current.densityTokens
    val highTris = entry.lodTriangleCounts[MeshLodTier.HIGH] ?: 0
    val formattedTris = LocaleFormatters.formatInteger(highTris)
    val statsLine = if (entry.isRigged) {
        stringResource(BuildStudioR.string.world_local_mesh_stats_rigged, formattedTris, LocaleFormatters.formatInteger(entry.jointCount))
    } else {
        stringResource(BuildStudioR.string.world_local_mesh_stats_static, formattedTris)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("local_mesh_card_${entry.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            // Card header: icon badge + filename + stats
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(badgeShape)
                        .background(contentCs.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.Object,
                        contentDescription = null,
                        tint = contentCs.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = entry.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isActiveOnTarget) {
                            Text(
                                text = stringResource(BuildStudioR.string.world_local_mesh_active_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Text(
                        text = statsLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 4 Interactive LOD chips: High | Med | Low | Lowest
            LinkpointHorizontalScrollStrip(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                for (tier in MeshLodTier.entries) {
                    val hasCustom = tier in entry.lodCustomFileNames
                    val tierTris = entry.lodTriangleCounts[tier]
                    val label = if (tierTris != null) {
                        "${lodTierShortLabel(ctx, tier)} (${LocaleFormatters.formatInteger(tierTris)})"
                    } else {
                        lodTierShortLabel(ctx, tier)
                    }
                    ThemedChip(
                        selected = hasCustom,
                        onClick = { onSelectLodSlot(tier) },
                        enabled = !isBusy,
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("local_mesh_lod_${entry.id}_${tier.name.lowercase()}"),
                    )
                }
            }

            // Card actions: Apply | Reload | Upload | Remove
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                ThemedButton(
                    onClick = onApply,
                    enabled = canApply,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("local_mesh_apply_${entry.id}"),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_local_mesh_apply_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onReload,
                    enabled = !isBusy,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("local_mesh_reload_${entry.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.microSpacing))
                    Text(
                        text = stringResource(BuildStudioR.string.world_local_mesh_reload_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onUpload,
                    enabled = !isBusy,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("local_mesh_upload_${entry.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.microSpacing))
                    Text(
                        text = stringResource(BuildStudioR.string.world_local_mesh_upload_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onRemove,
                    enabled = !isBusy,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("local_mesh_remove_${entry.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.DeletePermanent,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.microSpacing))
                    Text(
                        text = stringResource(BuildStudioR.string.world_local_mesh_remove_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun lodTierShortLabel(context: Context, tier: MeshLodTier): String = when (tier) {
    MeshLodTier.HIGH -> context.getString(BuildStudioR.string.world_local_mesh_lod_high)
    MeshLodTier.MEDIUM -> context.getString(BuildStudioR.string.world_local_mesh_lod_med)
    MeshLodTier.LOW -> context.getString(BuildStudioR.string.world_local_mesh_lod_low)
    MeshLodTier.LOWEST -> context.getString(BuildStudioR.string.world_local_mesh_lod_lowest)
}

private fun tryTakePersistableReadPermission(resolver: ContentResolver, uri: Uri) {
    if (uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true)) {
        SafReadGrantOwnership.process.retainForOtherConsumer(uri.toString())
    }
    val _ = runCatching {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

private fun querySafSnapshot(resolver: ContentResolver, uri: Uri): LocalMeshSafSnapshot? = runCatching {
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        OpenableColumns.SIZE,
    )
    resolver.query(uri, projection, null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
        val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
        LocalMeshSafSnapshot(lastModifiedMs = lastMod, sizeBytes = size)
    }
}.getOrNull()

private fun formatLocalMeshTooLargeError(context: Context, maxBytes: Long): String {
    val maxMb = (maxBytes / (1024L * 1024L)).coerceAtLeast(1L)
    return context.getString(ViewerResourceBridge.stringResByName("world_local_mesh_file_too_large", "Mesh file exceeds this device's %1\$d MB local preview limit."), maxMb)
}

fun readSafMeshBytes(
    context: Context,
    uri: Uri,
    maxBytes: Long = LOCAL_MESH_MAX_FILE_BYTES,
): SafMeshReadResult {
    val effectiveMaxBytes = maxBytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    val metadata = querySafDocumentMetadata(context, uri)
    val displayName = metadata.displayName ?: "local_mesh.dae"
    val reportedSize = metadata.reportedSize
    if (reportedSize != null) {
        if (reportedSize == 0L) return SafMeshReadResult.Unreadable
        if (reportedSize > effectiveMaxBytes.toLong()) {
            return SafMeshReadResult.FileTooLarge(
                maxBytes = maxBytes,
                reportedSizeBytes = reportedSize,
            )
        }
    }
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            if (reportedSize != null) {
                val expectedSize = reportedSize.toInt()
                val buffer = ByteArray(expectedSize)
                var offset = 0
                while (offset < expectedSize) {
                    val n = input.read(buffer, offset, expectedSize - offset)
                    if (n < 0) break
                    if (n == 0) continue
                    offset += n
                }
                if (offset == 0) return@use SafMeshReadResult.Unreadable
                if (offset < expectedSize) {
                    return@use SafMeshReadResult.Success(
                        displayName = displayName,
                        bytes = buffer.copyOf(offset),
                    )
                }
                val extraByte = input.read()
                if (extraByte < 0) {
                    return@use SafMeshReadResult.Success(
                        displayName = displayName,
                        bytes = buffer,
                    )
                }
                if (offset + 1 > effectiveMaxBytes) {
                    return@use SafMeshReadResult.FileTooLarge(maxBytes = maxBytes)
                }
                val out = java.io.ByteArrayOutputStream(
                    minOf(effectiveMaxBytes, (offset + 16 * 1024).coerceAtLeast(offset + 1)),
                )
                out.write(buffer, 0, offset)
                out.write(extraByte)
                var total = offset + 1
                val chunk = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    if (n == 0) continue
                    total += n
                    if (total > effectiveMaxBytes) {
                        return@use SafMeshReadResult.FileTooLarge(maxBytes = maxBytes)
                    }
                    out.write(chunk, 0, n)
                }
                SafMeshReadResult.Success(displayName = displayName, bytes = out.toByteArray())
            } else {
                val out = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    if (n == 0) continue
                    total += n
                    if (total > effectiveMaxBytes) {
                        return@use SafMeshReadResult.FileTooLarge(maxBytes = maxBytes)
                    }
                    out.write(chunk, 0, n)
                }
                if (total == 0) return@use SafMeshReadResult.Unreadable
                SafMeshReadResult.Success(displayName = displayName, bytes = out.toByteArray())
            }
        } ?: SafMeshReadResult.Unreadable
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        SafMeshReadResult.Unreadable
    }
}

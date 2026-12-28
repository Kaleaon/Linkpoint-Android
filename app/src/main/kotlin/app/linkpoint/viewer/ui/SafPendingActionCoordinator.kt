package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.viewer.data.SafPendingActionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Activity-recreation-safe wrapper around an SAF [androidx.activity.result.ActivityResultLauncher]
 * that persists compact serialized request metadata in `rememberSaveable` state across picker
 * invocations.
 */
internal class SafPendingMetadataLauncher<I, M>(
    private val launchInternal: (
        input: I,
        metadata: M,
        onUnavailable: (ActivityNotFoundException) -> Unit,
    ) -> Boolean,
    private val hasPendingInternal: () -> Boolean,
    private val clearInternal: () -> Unit,
) {
    /** `true` while a picker request with persisted metadata is currently in flight. */
    val hasPending: Boolean
        get() = hasPendingInternal()

    /**
     * Persists [metadata] in `rememberSaveable` state and launches the SAF picker with [input].
     * Clears the saved metadata and invokes [onUnavailable] if no system picker activity exists.
     */
    fun launch(
        input: I,
        metadata: M,
        onUnavailable: (ActivityNotFoundException) -> Unit = {},
    ): Boolean = launchInternal(input, metadata, onUnavailable)

    /** Clears any stored pending metadata without launching the picker. */
    fun clear() {
        clearInternal()
    }
}

/**
 * Remembers an SAF launcher whose compact target/request metadata survives Activity recreation
 * via `rememberSaveable`.
 *
 * Callers must only encode compact identifiers or filter metadata — never raw file payloads.
 */
@Composable
internal fun <I, M> rememberSafPendingMetadataLauncher(
    contract: ActivityResultContract<I, Uri?>,
    encodeMetadata: (M) -> String,
    decodeMetadata: (String) -> M?,
    onResult: (uri: Uri?, metadata: M?) -> Unit,
): SafPendingMetadataLauncher<I, M> {
    var encodedMetadata by rememberSaveable { mutableStateOf<String?>(null) }
    val latestEncode by rememberUpdatedState(encodeMetadata)
    val latestDecode by rememberUpdatedState(decodeMetadata)
    val latestOnResult by rememberUpdatedState(onResult)

    val launcher = rememberLauncherForActivityResult(contract = contract) { uri: Uri? ->
        val raw = encodedMetadata
        encodedMetadata = null
        val decoded = raw?.let { latestDecode(it) }
        latestOnResult(uri, decoded)
    }

    return remember(launcher) {
        SafPendingMetadataLauncher(
            launchInternal = { input, metadata, onUnavailable ->
                encodedMetadata = latestEncode(metadata)
                launcher.safeLaunch(input) { ex ->
                    encodedMetadata = null
                    onUnavailable(ex)
                }
            },
            hasPendingInternal = { encodedMetadata != null },
            clearInternal = { encodedMetadata = null },
        )
    }
}

/**
 * Activity-recreation-safe wrapper around [ActivityResultContracts.CreateDocument] that stages
 * binary or text export payloads into `cacheDir/saf_pending_actions/` on [Dispatchers.IO] and
 * persists only the opaque staging token and compact metadata in `rememberSaveable` state.
 */
internal class SafStagedExportLauncher<M>(
    private val launchBytesInternal: (
        suggestedFileName: String,
        bytes: ByteArray,
        metadata: M,
        onUnavailable: (ActivityNotFoundException) -> Unit,
        onStageError: (Throwable) -> Unit,
    ) -> Unit,
    private val launchTextInternal: (
        suggestedFileName: String,
        text: String,
        metadata: M,
        onUnavailable: (ActivityNotFoundException) -> Unit,
        onStageError: (Throwable) -> Unit,
    ) -> Unit,
    private val hasPendingInternal: () -> Boolean,
) {
    /** `true` while payload staging or the `CreateDocument` picker is currently in flight. */
    val hasPending: Boolean
        get() = hasPendingInternal()

    /** Stages [bytes] on [Dispatchers.IO], saves the opaque token + [metadata], and launches SAF. */
    fun launchBytes(
        suggestedFileName: String,
        bytes: ByteArray,
        metadata: M,
        onUnavailable: (ActivityNotFoundException) -> Unit = {},
        onStageError: (Throwable) -> Unit = {},
    ) {
        launchBytesInternal(suggestedFileName, bytes, metadata, onUnavailable, onStageError)
    }

    /** Stages UTF-8 [text] on [Dispatchers.IO], saves the opaque token + [metadata], and launches SAF. */
    fun launchText(
        suggestedFileName: String,
        text: String,
        metadata: M,
        onUnavailable: (ActivityNotFoundException) -> Unit = {},
        onStageError: (Throwable) -> Unit = {},
    ) {
        launchTextInternal(suggestedFileName, text, metadata, onUnavailable, onStageError)
    }
}

/**
 * Remembers a disk-staged `CreateDocument` launcher backed by [SafPendingActionStore] and
 * `rememberSaveable`.
 *
 * - Payloads are staged on [Dispatchers.IO] into `cacheDir/saf_pending_actions/` and never stored
 *   in Android `Bundle` state.
 * - Restored active tokens are re-registered with [SafPendingActionStore.registerActiveToken] so
 *   background TTL sweeps never evict an in-flight export.
 * - Cancelling the picker (`uri == null`) or failing to launch immediately discards the staged
 *   cache file on [Dispatchers.IO].
 * - Missing staged files when `uri != null` automatically invoke
 *   [SafPendingActionStore.deleteEmptyDocumentBestEffort] and report failure through [onFailure].
 */
@Composable
internal fun <M> rememberSafStagedExportLauncher(
    mimeType: String,
    encodeMetadata: (M) -> String,
    decodeMetadata: (String) -> M?,
    openErrorMessage: String? = null,
    missingPayloadMessage: String? = null,
    onSuccess: (bytesWritten: Long, metadata: M?) -> Unit,
    onFailure: (error: Throwable, metadata: M?) -> Unit,
): SafStagedExportLauncher<M> {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingToken by rememberSaveable { mutableStateOf<String?>(null) }
    var encodedMetadata by rememberSaveable { mutableStateOf<String?>(null) }
    var isStaging by remember { mutableStateOf(false) }

    val latestEncode by rememberUpdatedState(encodeMetadata)
    val latestDecode by rememberUpdatedState(decodeMetadata)
    val latestOpenError by rememberUpdatedState(openErrorMessage)
    val latestMissingMessage by rememberUpdatedState(missingPayloadMessage)
    val latestOnSuccess by rememberUpdatedState(onSuccess)
    val latestOnFailure by rememberUpdatedState(onFailure)

    LaunchedEffect(pendingToken) {
        val active = pendingToken
        if (active != null) {
            SafPendingActionStore.registerActiveToken(active)
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(mimeType),
    ) { uri: Uri? ->
        val token = pendingToken
        val rawMeta = encodedMetadata
        pendingToken = null
        encodedMetadata = null
        val decodedMeta = rawMeta?.let { latestDecode(it) }

        if (uri == null) {
            if (token != null) {
                val _ = scope.launch(Dispatchers.IO) {
                    SafPendingActionStore.discardStaged(ctx.cacheDir, token)
                }
            }
            return@rememberLauncherForActivityResult
        }

        val _ = scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedToUri(
                    context = ctx,
                    uri = uri,
                    token = token,
                    openErrorMessage = latestOpenError,
                    missingPayloadMessage = latestMissingMessage,
                )
            }
            outcome.fold(
                onSuccess = { bytesWritten ->
                    latestOnSuccess(bytesWritten, decodedMeta)
                },
                onFailure = { err ->
                    latestOnFailure(err, decodedMeta)
                },
            )
        }
    }

    fun stageAndLaunch(
        suggestedFileName: String,
        bytes: ByteArray,
        metadata: M,
        onUnavailable: (ActivityNotFoundException) -> Unit,
        onStageError: (Throwable) -> Unit,
    ) {
        val previousToken = pendingToken
        pendingToken = null
        encodedMetadata = null
        if (previousToken != null) {
            val _ = scope.launch(Dispatchers.IO) {
                SafPendingActionStore.discardStaged(ctx.cacheDir, previousToken)
            }
        }
        isStaging = true
        val _ = scope.launch {
            var stagedToken: String? = null
            try {
                val token = withContext(Dispatchers.IO) {
                    val created = SafPendingActionStore.stageBytes(ctx.cacheDir, bytes)
                    if (!coroutineContext.isActive) {
                        SafPendingActionStore.discardStaged(ctx.cacheDir, created)
                        throw CancellationException("SAF export staging cancelled before launch")
                    }
                    created
                }
                stagedToken = token
                pendingToken = token
                encodedMetadata = latestEncode(metadata)
                isStaging = false
                val launched = launcher.safeLaunch(suggestedFileName) { ex ->
                    pendingToken = null
                    encodedMetadata = null
                    val _ = scope.launch(Dispatchers.IO) {
                        SafPendingActionStore.discardStaged(ctx.cacheDir, token)
                    }
                    onUnavailable(ex)
                }
                if (!launched) {
                    stagedToken = null
                }
            } catch (ce: CancellationException) {
                isStaging = false
                val orphan = stagedToken
                if (orphan != null && pendingToken == orphan) {
                    pendingToken = null
                    encodedMetadata = null
                    withContext(NonCancellable + Dispatchers.IO) {
                        SafPendingActionStore.discardStaged(ctx.cacheDir, orphan)
                    }
                }
                throw ce
            } catch (t: Throwable) {
                isStaging = false
                val orphan = stagedToken
                if (orphan != null) {
                    pendingToken = null
                    encodedMetadata = null
                    withContext(NonCancellable + Dispatchers.IO) {
                        SafPendingActionStore.discardStaged(ctx.cacheDir, orphan)
                    }
                }
                onStageError(t)
            }
        }
    }

    return remember(launcher) {
        SafStagedExportLauncher(
            launchBytesInternal = { suggestedFileName, bytes, metadata, onUnavailable, onStageError ->
                stageAndLaunch(suggestedFileName, bytes, metadata, onUnavailable, onStageError)
            },
            launchTextInternal = { suggestedFileName, text, metadata, onUnavailable, onStageError ->
                stageAndLaunch(suggestedFileName, text.toByteArray(Charsets.UTF_8), metadata, onUnavailable, onStageError)
            },
            hasPendingInternal = { isStaging || pendingToken != null },
        )
    }
}

/** Convenience overload of [rememberSafStagedExportLauncher] for exports with no extra metadata. */
@Composable
internal fun rememberSafStagedExportLauncher(
    mimeType: String,
    openErrorMessage: String? = null,
    missingPayloadMessage: String? = null,
    onSuccess: (bytesWritten: Long) -> Unit,
    onFailure: (error: Throwable) -> Unit,
): SafStagedExportLauncher<Unit> = rememberSafStagedExportLauncher(
    mimeType = mimeType,
    encodeMetadata = { "" },
    decodeMetadata = { Unit },
    openErrorMessage = openErrorMessage,
    missingPayloadMessage = missingPayloadMessage,
    onSuccess = { bytesWritten, _ -> onSuccess(bytesWritten) },
    onFailure = { error, _ -> onFailure(error) },
)

package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * Recreation-safe coordinator for SAF `CreateDocument` flows.
 *
 * Persists only an opaque staging token and optional compact metadata in `rememberSaveable` so
 * Activity recreation never triggers `TransactionTooLargeException` and never loses pending
 * payloads. Staged cache files are written on `Dispatchers.IO`, protected from cache sweeps while
 * pending, and deleted immediately on completion, picker cancellation, or launch failure.
 */
@Stable
class SafPendingCreateDocumentLauncher internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val launcher: ActivityResultLauncher<String>,
    private val getPendingToken: () -> String?,
    private val setPendingToken: (String?) -> Unit,
    private val setPendingMetadata: (String?) -> Unit,
) {
    private var stagingInFlight by mutableStateOf(false)

    /** `true` when a staging write or SAF picker request is currently pending. */
    val hasPending: Boolean
        get() = stagingInFlight || getPendingToken() != null

    /**
     * Stages [content] (UTF-8 text) to app cache on `Dispatchers.IO`, persists the opaque token
     * and compact [metadata] in `rememberSaveable`, and launches `CreateDocument`.
     *
     * When [requireIdle] is `true`, returns immediately if another request is already in flight.
     */
    fun launchWithStagedText(
        suggestedFileName: String,
        content: String,
        metadata: String? = null,
        requireIdle: Boolean = false,
        onStageFailed: (Throwable) -> Unit = {},
        onUnavailable: (ActivityNotFoundException) -> Unit = {},
    ) {
        if (requireIdle && hasPending) return
        stagingInFlight = true
        val _ = scope.launch {
            val previousToken = getPendingToken()
            var stagedToken: String? = null
            try {
                val token = withContext(Dispatchers.IO) {
                    if (previousToken != null) {
                        val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, previousToken)
                    }
                    SafPendingActionStore.stageText(context.cacheDir, content)
                }
                stagedToken = token
                setPendingToken(token)
                setPendingMetadata(metadata)
                stagingInFlight = false
                val launched = launcher.safeLaunch(suggestedFileName) { err ->
                    setPendingToken(null)
                    setPendingMetadata(null)
                    val _ = scope.launch(Dispatchers.IO) {
                        val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, token)
                    }
                    onUnavailable(err)
                }
                if (!launched) {
                    stagedToken = null
                }
            } catch (ce: CancellationException) {
                stagingInFlight = false
                val tokenToClean = stagedToken
                if (tokenToClean != null) {
                    setPendingToken(null)
                    setPendingMetadata(null)
                    withContext(NonCancellable + Dispatchers.IO) {
                        val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, tokenToClean)
                    }
                }
                throw ce
            } catch (err: Throwable) {
                stagingInFlight = false
                val tokenToClean = stagedToken
                if (tokenToClean != null) {
                    setPendingToken(null)
                    setPendingMetadata(null)
                    val _ = scope.launch(Dispatchers.IO) {
                        val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, tokenToClean)
                    }
                }
                onStageFailed(err)
            }
        }
    }

    /**
     * Stages [bytes] to app cache on `Dispatchers.IO`, persists the opaque token and compact
     * [metadata] in `rememberSaveable`, and launches `CreateDocument`.
     */
    fun launchWithStagedBytes(
        suggestedFileName: String,
        bytes: ByteArray,
        metadata: String? = null,
        requireIdle: Boolean = false,
        onStageFailed: (Throwable) -> Unit = {},
        onUnavailable: (ActivityNotFoundException) -> Unit = {},
    ) {
        launchWithStagedStream(
            suggestedFileName = suggestedFileName,
            metadata = metadata,
            requireIdle = requireIdle,
            writer = { out -> out.write(bytes) },
            onStageFailed = onStageFailed,
            onUnavailable = onUnavailable,
        )
    }

    /**
     * Streams a large binary payload via [writer] directly into app cache on `Dispatchers.IO`
     * without buffering it in heap memory, persists the opaque token and compact [metadata] in
     * `rememberSaveable`, and launches `CreateDocument`.
     */
    fun launchWithStagedStream(
        suggestedFileName: String,
        metadata: String? = null,
        requireIdle: Boolean = false,
        writer: (OutputStream) -> Unit,
        onStageFailed: (Throwable) -> Unit = {},
        onUnavailable: (ActivityNotFoundException) -> Unit = {},
    ) {
        if (requireIdle && hasPending) return
        stagingInFlight = true
        val _ = scope.launch {
            val previousToken = getPendingToken()
            var stagedToken: String? = null
            try {
                val token = withContext(Dispatchers.IO) {
                    if (previousToken != null) {
                        val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, previousToken)
                    }
                    SafPendingActionStore.stageStream(context.cacheDir, writer)
                }
                stagedToken = token
                setPendingToken(token)
                setPendingMetadata(metadata)
                stagingInFlight = false
                val launched = launcher.safeLaunch(suggestedFileName) { err ->
                    setPendingToken(null)
                    setPendingMetadata(null)
                    val _ = scope.launch(Dispatchers.IO) {
                        val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, token)
                    }
                    onUnavailable(err)
                }
                if (!launched) {
                    stagedToken = null
                }
            } catch (ce: CancellationException) {
                stagingInFlight = false
                val tokenToClean = stagedToken
                if (tokenToClean != null) {
                    setPendingToken(null)
                    setPendingMetadata(null)
                    withContext(NonCancellable + Dispatchers.IO) {
                        val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, tokenToClean)
                    }
                }
                throw ce
            } catch (err: Throwable) {
                stagingInFlight = false
                val tokenToClean = stagedToken
                if (tokenToClean != null) {
                    setPendingToken(null)
                    setPendingMetadata(null)
                    val _ = scope.launch(Dispatchers.IO) {
                        val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, tokenToClean)
                    }
                }
                onStageFailed(err)
            }
        }
    }

    /**
     * Persists compact [metadata] in `rememberSaveable` (without disk payload staging) and
     * launches `CreateDocument`. Clears [metadata] if launching fails.
     */
    fun launchWithMetadataOnly(
        suggestedFileName: String,
        metadata: String,
        onUnavailable: (ActivityNotFoundException) -> Unit = {},
    ): Boolean {
        val previousToken = getPendingToken()
        if (previousToken != null) {
            setPendingToken(null)
            val _ = scope.launch(Dispatchers.IO) {
                val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, previousToken)
            }
        }
        setPendingMetadata(metadata)
        return launcher.safeLaunch(suggestedFileName) { err ->
            setPendingMetadata(null)
            onUnavailable(err)
        }
    }
}

/**
 * Remembers a recreation-safe SAF `CreateDocument` launcher backed by `rememberSaveable` and
 * [SafPendingActionStore].
 *
 * When the user cancels the picker (`uri == null`), any staged cache file is automatically
 * discarded on `Dispatchers.IO` and [onDocumentCreated] is not invoked. When a non-null [Uri] is
 * returned, [onDocumentCreated] receives `(uri, token, metadata)` and is responsible for writing
 * via [SafPendingActionStore.writeStagedPayloadToUri] (or deleting orphan documents via
 * [SafPendingActionStore.deleteOrphanDocument] for metadata-only flows).
 */
@Composable
fun rememberSafPendingCreateDocumentLauncher(
    mimeType: String,
    onDocumentCreated: (uri: Uri, token: String?, metadata: String?) -> Unit,
): SafPendingCreateDocumentLauncher {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingToken by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMetadata by rememberSaveable { mutableStateOf<String?>(null) }
    val latestOnDocumentCreated by rememberUpdatedState(onDocumentCreated)

    LaunchedEffect(pendingToken) {
        val activeToken = pendingToken
        if (activeToken != null) {
            SafPendingActionStore.registerActiveToken(activeToken)
        }
        val _ = withContext(Dispatchers.IO) {
            SafPendingActionStore.sweepExpiredOnce(context.cacheDir)
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(mimeType),
    ) { uri: Uri? ->
        val token = pendingToken
        val metadata = pendingMetadata
        pendingToken = null
        pendingMetadata = null
        if (uri == null) {
            if (token != null) {
                val _ = scope.launch(Dispatchers.IO) {
                    val _ = SafPendingActionStore.discardStagedFile(context.cacheDir, token)
                }
            }
            return@rememberLauncherForActivityResult
        }
        latestOnDocumentCreated(uri, token, metadata)
    }

    return remember(context, scope, launcher) {
        SafPendingCreateDocumentLauncher(
            context = context,
            scope = scope,
            launcher = launcher,
            getPendingToken = { pendingToken },
            setPendingToken = { pendingToken = it },
            setPendingMetadata = { pendingMetadata = it },
        )
    }
}

/**
 * Recreation-safe coordinator for SAF `OpenDocument` flows that need to remember a compact target
 * identifier (such as a mesh UUID or LOD slot) across Activity recreation.
 */
@Stable
class SafPendingOpenDocumentLauncher internal constructor(
    private val launcher: ActivityResultLauncher<Array<String>>,
    private val setPendingTarget: (String?) -> Unit,
) {
    fun launch(
        mimeTypes: Array<String>,
        target: String,
        onUnavailable: (ActivityNotFoundException) -> Unit = {},
    ): Boolean {
        setPendingTarget(target)
        return launcher.safeLaunch(mimeTypes) { err ->
            setPendingTarget(null)
            onUnavailable(err)
        }
    }
}

/**
 * Remembers a recreation-safe SAF `OpenDocument` launcher backed by `rememberSaveable`.
 *
 * When the picker returns, [onDocumentPicked] receives the returned [Uri] (or `null` if cancelled)
 * alongside the persisted compact target string.
 */
@Composable
fun rememberSafPendingOpenDocumentLauncher(
    onDocumentPicked: (uri: Uri?, target: String?) -> Unit,
): SafPendingOpenDocumentLauncher {
    var pendingTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val latestOnDocumentPicked by rememberUpdatedState(onDocumentPicked)

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        val target = pendingTarget
        pendingTarget = null
        latestOnDocumentPicked(uri, target)
    }

    return remember(launcher) {
        SafPendingOpenDocumentLauncher(
            launcher = launcher,
            setPendingTarget = { pendingTarget = it },
        )
    }
}

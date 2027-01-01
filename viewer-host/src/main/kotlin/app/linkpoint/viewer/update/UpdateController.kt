package app.linkpoint.viewer.update

import android.app.Application
import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import android.util.Log
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.updateDeferredInstall
import app.linkpoint.viewer.data.updateLastCheckMs
import app.linkpoint.viewer.data.updateSkippedTag
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** UI states for the self-update flow, observed by both the popup gate and the Settings row. */
sealed interface UpdateUiState {
    data object Idle : UpdateUiState

    data object Checking : UpdateUiState

    /** A manual check finished and the installed build is the latest one. */
    data class UpToDate(
        val versionName: String,
    ) : UpdateUiState

    data class Available(
        val release: ReleaseInfo,
        val currentVersionName: String,
    ) : UpdateUiState

    data class Downloading(
        val release: ReleaseInfo,
        val downloaded: Long,
        val total: Long,
    ) : UpdateUiState {
        val fraction: Float
            get() = if (total > 0) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
        val percent: Int get() = (fraction * 100).toInt()
    }

    /** The verified APK is downloaded and waiting for a foreground install trigger. */
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val apk: File,
    ) : UpdateUiState

    /** The APK is downloaded but Android still needs this app's per-app install grant. */
    data class NeedsInstallPermission(
        val release: ReleaseInfo,
        val apk: File,
    ) : UpdateUiState

    data class Failed(
        val message: UiText,
        val release: ReleaseInfo? = null,
    ) : UpdateUiState
}

/**
 * Owns the GitHub-release update flow: throttled automatic checks at launch,
 * manual checks from Settings, APK download with progress, and the hand-off
 * to the system installer (via the per-app install-permission detour when
 * Android requires it). All network failures are silent for automatic checks
 * and plain-language [UpdateUiState.Failed] for user-visible ones.
 */
class UpdateController(
    private val app: Application,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val appInForeground: StateFlow<Boolean> = MutableStateFlow(true),
    private val checker: UpdateChecker = UpdateChecker(versionName = AppVersion.read(app).versionName),
    private val notificationPoster: UpdateNotificationPoster = AndroidUpdateNotificationPoster(app),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val signerVerifier: (File) -> Boolean = { UpdateSigner.apkMatchesInstalledSigner(app, it) },
    private val canRequestInstall: () -> Boolean = { UpdateInstaller.canRequestInstall(app) },
    private val launchInstaller: (File) -> Unit = { UpdateInstaller.launchInstall(app, it) },
    private val doNotDisturb: StateFlow<Boolean> = MutableStateFlow(false),
    private val notifyAppUpdates: StateFlow<Boolean> = MutableStateFlow(true),
    private val freeSpaceProvider: (File) -> Long = { dir -> queryAllocatableSpaceBytes(app, dir) },
    private val reclaimSpace: (bytesToFree: Long) -> Long = { 0L },
    private val minFreeDiskBytesProvider: () -> Long = {
        prefs.cacheMinFreeDiskMb.toLong().coerceAtLeast(0L) * AssetCacheManager.BYTES_PER_MIB
    },
    private val installerStagingHeadroomBytes: Long = UpdateChecker.INSTALLER_STAGING_HEADROOM_BYTES,
) {
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state

    @Volatile
    private var pendingInstallFromNotification = false

    @Volatile
    private var autoCheckSuppressed = false

    @Volatile
    private var activeDownloadFile: File? = null

    @Volatile
    private var downloadJob: Job? = null

    val isAutoCheckSuppressed: Boolean
        get() = autoCheckSuppressed

    fun setAutoCheckSuppressed(suppressed: Boolean) {
        autoCheckSuppressed = suppressed
        if (suppressed && _state.value is UpdateUiState.Available) {
            _state.value = UpdateUiState.Idle
        }
    }

    /**
     * Evicts idle HTTP connections from the update checker under memory pressure without
     * interrupting active update checks or downloads.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        val _ = tier
        checker.evictIdleConnections()
    }

    companion object {
        /** Automatic checks hit the network at most once per 6 hours. */
        const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

        /**
         * Resolve [assetName] strictly inside [updatesDir], rejecting unsafe filenames and
         * verifying canonical parent containment so neither downloads nor error cleanup can
         * ever touch paths outside [updatesDir].
         */
        fun resolveUpdateApkFile(
            updatesDir: File,
            assetName: String,
        ): File {
            require(isSafeApkAssetName(assetName)) {
                "Rejected unsafe update asset filename"
            }
            val canonicalDir = updatesDir.canonicalFile
            val dest = File(canonicalDir, assetName).canonicalFile
            require(dest.parentFile == canonicalDir) {
                "Update destination escapes updates directory"
            }
            return dest
        }

        /**
         * Delete stale downloaded APKs (and partial files) in [updatesDir], optionally
         * preserving [keepFile] when an install-permission flow still references it.
         */
        fun pruneUpdateApks(
            updatesDir: File,
            keepFile: File? = null,
        ): Int {
            if (!updatesDir.isDirectory) return 0
            val keepPath =
                keepFile?.let { f ->
                    runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
                }
            var deleted = 0
            for (file in updatesDir.listFiles().orEmpty()) {
                if (!file.isFile) continue
                val path = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                if (keepPath != null && path == keepPath) continue
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
            return deleted
        }

        /**
         * Queries allocatable bytes on [dir]'s storage volume using
         * [StorageManager.getAllocatableBytes], falling back to [StatFs.getAvailableBytes] and
         * [File.getUsableSpace].
         */
        internal fun queryAllocatableSpaceBytes(
            context: Context,
            dir: File,
        ): Long {
            var target: File? = dir
            while (target != null && !target.exists()) target = target.parentFile
            val resolved = target ?: context.cacheDir
            val androidReported = runCatching {
                val sm = context.getSystemService(StorageManager::class.java)
                if (sm != null) {
                    sm.getAllocatableBytes(sm.getUuidForPath(resolved))
                } else {
                    StatFs(resolved.absolutePath).availableBytes
                }
            }.getOrElse {
                runCatching { StatFs(resolved.absolutePath).availableBytes }.getOrDefault(0L)
            }
            return if (androidReported > 0L) androidReported else resolved.usableSpace.coerceAtLeast(0L)
        }

        /** Returns the total bytes currently occupied by regular files in [updatesDir]. */
        internal fun cachedUpdateBytes(updatesDir: File): Long {
            if (!updatesDir.isDirectory) return 0L
            var total = 0L
            for (file in updatesDir.listFiles().orEmpty()) {
                if (file.isFile) {
                    total += file.length().coerceAtLeast(0L)
                }
            }
            return total
        }

        /**
         * Reclaims up to [bytesToFree] bytes of idle APK files in [updatesDir] (oldest first),
         * never deleting [keepFile].
         */
        internal fun reclaimUpdateApks(
            updatesDir: File,
            bytesToFree: Long,
            keepFile: File? = null,
        ): PurgeResult {
            if (bytesToFree <= 0L || !updatesDir.isDirectory) return PurgeResult()
            val keepPath = keepFile?.let { f ->
                runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
            }
            val candidates = updatesDir.listFiles()
                .orEmpty()
                .filter { it.isFile }
                .sortedBy { it.lastModified() }
            var filesRemoved = 0
            var bytesFreed = 0L
            for (file in candidates) {
                if (bytesFreed >= bytesToFree) break
                val path = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                if (keepPath != null && path == keepPath) continue
                val size = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    filesRemoved++
                    bytesFreed += size
                }
            }
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }
    }

    private fun updatesDir(): File = File(app.cacheDir, "updates")

    /** Returns the total bytes currently stored under `cacheDir/updates`. */
    fun cachedUpdateBytes(): Long = cachedUpdateBytes(updatesDir())

    /**
     * Reclaims up to [bytesToFree] bytes of idle update APKs while preserving any APK that is
     * actively downloading or referenced by [UpdateUiState.ReadyToInstall] /
     * [UpdateUiState.NeedsInstallPermission].
     */
    fun reclaimUpdateApks(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val current = _state.value
        val protectedFile = when (current) {
            is UpdateUiState.ReadyToInstall -> current.apk
            is UpdateUiState.NeedsInstallPermission -> current.apk
            is UpdateUiState.Downloading -> activeDownloadFile ?: return PurgeResult()
            else -> deferredApkFile()
        }
        return reclaimUpdateApks(
            updatesDir = updatesDir(),
            bytesToFree = bytesToFree,
            keepFile = protectedFile,
        )
    }

    /** Clears all idle APKs under `cacheDir/updates` while preserving any in-use APK. */
    fun clearIdleUpdateApks(): PurgeResult = reclaimUpdateApks(Long.MAX_VALUE)

    private fun currentVersion() = AppVersion.read(app)

    private fun currentRun(): Int {
        val version = currentVersion()
        return installedRun(version.versionName, version.versionCode)
    }

    private fun busy(): Boolean = _state.value is UpdateUiState.Checking || _state.value is UpdateUiState.Downloading

    private fun clearNotificationState() {
        pendingInstallFromNotification = false
        notificationPoster.cancel()
    }

    fun setStateForTest(state: UpdateUiState) {
        _state.value = state
    }

    /** Persist [release]'s verified APK as deferred so "Later"/process death keeps it. */
    private fun persistDeferred(release: ReleaseInfo) {
        val asset = release.apk ?: return
        prefs.updateDeferredInstall = listOf(
            release.tag,
            release.name.orEmpty().replace("\n", " "),
            asset.name,
            asset.downloadUrl,
            asset.sizeBytes.toString(),
            asset.sha256.orEmpty(),
        ).joinToString("\n")
    }

    private fun clearDeferred() {
        prefs.updateDeferredInstall = ""
    }

    /** The deferred APK file named by [Prefs.updateDeferredInstall], or null when none/unsafe. */
    private fun deferredApkFile(): File? {
        val assetName = prefs.updateDeferredInstall.split("\n").getOrNull(2) ?: return null
        return runCatching { resolveUpdateApkFile(updatesDir(), assetName) }.getOrNull()
    }

    /**
     * Re-surface a deferred verified APK as [UpdateUiState.ReadyToInstall] without
     * re-downloading. The signer is re-verified; a stale deferral (no longer newer
     * than installed, skipped, file gone) clears itself and its file. Returns true
     * when a state was set (ready or signer-failed).
     */
    private fun restoreDeferredInstall(): Boolean {
        if (_state.value !is UpdateUiState.Idle) return false
        val fields = prefs.updateDeferredInstall.split("\n")
        if (fields.size != 6 || fields[0].isBlank()) return false
        val apk = deferredApkFile()
        val release = ReleaseInfo(
            tag = fields[0],
            name = fields[1].takeIf { it.isNotBlank() },
            run = runFromVersion(fields[0]),
            apk = ReleaseAsset(
                name = fields[2],
                downloadUrl = fields[3],
                sizeBytes = fields[4].toLongOrNull() ?: -1L,
                sha256 = fields[5].takeIf { it.isNotBlank() },
            ),
        )
        if (apk == null || !apk.isFile ||
            !isUpdateAvailable(release, currentRun(), prefs.updateSkippedTag)
        ) {
            clearDeferred()
            if (apk != null) {
                val _ = runCatching { apk.delete() }
            }
            return false
        }
        if (!signerVerifier(apk)) {
            clearDeferred()
            val _ = runCatching { apk.delete() }
            _state.value = UpdateUiState.Failed(
                UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_SIGNER_MISMATCH),
                ),
                release,
            )
            return true
        }
        _state.value = UpdateUiState.ReadyToInstall(release, apk)
        return true
    }

    /**
     * Tag of a deferred verified APK still waiting to install, or null when
     * none is staged. Read-only: the login status row uses it to offer the
     * install without re-popping the dialog or mutating state.
     */
    fun deferredInstallTag(): String? {
        val fields = prefs.updateDeferredInstall.split("\n")
        if (fields.size != 6 || fields[0].isBlank()) return null
        val apk = deferredApkFile() ?: return null
        if (!apk.isFile) return null
        val release = ReleaseInfo(tag = fields[0], name = null, run = runFromVersion(fields[0]), apk = null)
        return fields[0].takeIf { isUpdateAvailable(release, currentRun(), prefs.updateSkippedTag) }
    }

    /**
     * Install the deferred verified APK from an explicit tap (login status
     * row): restore re-verifies the signer exactly as launch/foreground
     * restore does, then the installer (or permission detour) launches.
     */
    fun installDeferred() {
        if (restoreDeferredInstall() && _state.value is UpdateUiState.ReadyToInstall) {
            installReady()
        }
    }

    /**
     * Once-per-launch automatic check. Throttled by [Prefs.updateLastCheckMs]
     * and fully silent: offline, rate-limited, or skipped releases change
     * nothing on screen.
     */
    fun checkAuto(nowMs: Long = System.currentTimeMillis()) {
        if (busy()) return
        if (restoreDeferredInstall()) return
        if (autoCheckSuppressed) return
        val current = _state.value
        if (current is UpdateUiState.NeedsInstallPermission || current is UpdateUiState.ReadyToInstall) {
            return
        }
        val dir = updatesDir()
        val _ = scope.launch(ioDispatcher) {
            val _ = pruneUpdateApks(dir)
        }
        if (nowMs - prefs.updateLastCheckMs < AUTO_CHECK_INTERVAL_MS) return
        prefs.updateLastCheckMs = nowMs
        val _ = scope.launch {
            val release = checker.fetchLatest() ?: return@launch
            if (!autoCheckSuppressed && isUpdateAvailable(release, currentRun(), prefs.updateSkippedTag)) {
                _state.value = UpdateUiState.Available(release, currentVersion().versionName)
            }
        }
    }

    /**
     * Manual check from Settings: ignores the throttle and the skip list (the
     * user explicitly asked), and reports "up to date" as a state so the
     * Settings row can say so.
     */
    fun checkManual() {
        if (busy()) return
        prefs.updateLastCheckMs = System.currentTimeMillis()
        _state.value = UpdateUiState.Checking
        scope.launch {
            val release = checker.fetchLatest()
            _state.value =
                when {
                    release == null -> {
                        UpdateUiState.Failed(
                            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_CHECK)),
                        )
                    }

                    isUpdateAvailable(release, currentRun(), skippedTag = null) -> {
                        UpdateUiState.Available(release, currentVersion().versionName)
                    }

                    else -> {
                        UpdateUiState.UpToDate(currentVersion().versionName)
                    }
                }
        }
    }

    /**
     * Cancel an in-flight download: the partial APK is deleted and the flow
     * returns to [UpdateUiState.Available] so the user can retry, skip, or
     * dismiss. No-op unless a download is actually running.
     */
    fun cancelDownload() {
        val current = _state.value as? UpdateUiState.Downloading ?: return
        downloadJob?.cancel()
        downloadJob = null
        activeDownloadFile?.let { partial -> val _ = runCatching { partial.delete() } }
        activeDownloadFile = null
        _state.value = UpdateUiState.Available(current.release, currentVersion().versionName)
    }

    /** Download + verify the release APK, then ask before installing it. */
    fun downloadAndInstall(release: ReleaseInfo) {
        if (_state.value is UpdateUiState.Downloading) return
        clearNotificationState()
        val asset =
            release.apk ?: run {
                _state.value =
                    UpdateUiState.Failed(
                        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_NO_APK)),
                        release,
                    )
                return
            }
        _state.value = UpdateUiState.Downloading(release, 0L, asset.sizeBytes)
        downloadJob = scope.launch {
            val dir = updatesDir()
            val dest =
                runCatching {
                    withContext(ioDispatcher) {
                        val resolved = resolveUpdateApkFile(dir, asset.name)
                        val _ = pruneUpdateApks(dir)
                        resolved
                    }
                }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    _state.value =
                        UpdateUiState.Failed(
                            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_INVALID_FILE_NAME)),
                            release,
                        )
                    return@launch
                }
            val preflightFailure =
                withContext(ioDispatcher) {
                    checkStoragePreflight(dir = dir, expectedApkBytes = asset.sizeBytes)
                }
            if (preflightFailure != null) {
                _state.value =
                    UpdateUiState.Failed(
                        UiText.StringResource(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_DOWNLOAD_DETAIL),
                            downloadDetail(preflightFailure),
                        ),
                        release,
                    )
                return@launch
            }
            var lastPercent = -1
            activeDownloadFile = dest
            val result =
                try {
                    checker.download(asset, dest) { downloaded, total ->
                        val pct = if (total > 0) (downloaded * 100 / total).toInt() else 0
                        if (pct != lastPercent && _state.value is UpdateUiState.Downloading) {
                            lastPercent = pct
                            _state.value = UpdateUiState.Downloading(release, downloaded, total)
                        }
                    }
                } finally {
                    activeDownloadFile = null
                }
            downloadJob = null
            result.fold(
                onSuccess = { file ->
                    // Signer gate (TeleFlip parity): the downloaded APK must
                    // carry the installed app's signing key before the system
                    // installer ever sees it. A mismatch deletes the file.
                    if (signerVerifier(file)) {
                        // Ask before installing: the verified APK waits in
                        // ReadyToInstall until the user taps Install.
                        installOrAskPermission(release, file, userConfirmedInstall = false)
                    } else {
                        val _ = runCatching { file.delete() }
                        _state.value =
                            UpdateUiState.Failed(
                                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_SIGNER_MISMATCH)),
                                release,
                            )
                    }
                },
                onFailure = { e ->
                    // A user cancel already moved the state back to Available;
                    // never overwrite it with a failure notice.
                    if (e is CancellationException || _state.value !is UpdateUiState.Downloading) {
                        return@fold
                    }
                    val _ = runCatching {
                        Log.w("UpdateController", "Update download failed (${e::class.java.simpleName}): ${e.message}", e)
                    }
                    val detail =
                        (e as? UpdateDownloadException)?.let { downloadDetail(it.kind) }
                            ?: runCatching {
                                ViewerHostBridge.formatExceptionUserFacing(app, e)
                            }.getOrNull()
                                ?.takeIf { it.isNotBlank() }
                                ?.let { UiText.DynamicString(it) }
                    _state.value =
                        UpdateUiState.Failed(
                            if (detail == null) {
                                UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_DOWNLOAD))
                            } else {
                                UiText.StringResource(
                                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_DOWNLOAD_DETAIL),
                                    detail,
                                )
                            },
                            release,
                        )
                },
            )
        }
    }

    /** Localized detail for a typed download failure; English stays byte-identical. */
    private fun downloadDetail(kind: UpdateDownloadException.Kind): UiText = when (kind) {
        is UpdateDownloadException.Kind.ExceedsMaxSize ->
            UiText.PluralResource(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_UPDATE_DOWNLOAD_DETAIL_EXCEEDS),
                kind.maxBytes.toPluralQuantity(),
                kind.maxBytes,
            )

        is UpdateDownloadException.Kind.ExceededMaxSize ->
            UiText.PluralResource(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_UPDATE_DOWNLOAD_DETAIL_EXCEEDED),
                kind.maxBytes.toPluralQuantity(),
                kind.maxBytes,
            )

        is UpdateDownloadException.Kind.Http ->
            UiText.StringResource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_DOWNLOAD_DETAIL_HTTP),
                kind.code,
            )

        is UpdateDownloadException.Kind.Incomplete ->
            UiText.PluralResource(
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_UPDATE_DOWNLOAD_DETAIL_INCOMPLETE),
                kind.expectedBytes.toPluralQuantity(),
                kind.writtenBytes,
                kind.expectedBytes,
            )

        UpdateDownloadException.Kind.ChecksumMismatch ->
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_DOWNLOAD_DETAIL_CHECKSUM))

        is UpdateDownloadException.Kind.InsufficientStorage ->
            UiText.StringResource(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_DOWNLOAD_DETAIL_INSUFFICIENT_STORAGE),
                AssetCacheManager.formatBytes(kind.requiredBytes),
                AssetCacheManager.formatBytes(kind.availableBytes),
            )
    }

    private fun checkStoragePreflight(
        dir: File,
        expectedApkBytes: Long,
    ): UpdateDownloadException.Kind.InsufficientStorage? {
        val required = UpdateChecker.requiredStorageBytes(
            expectedApkBytes = expectedApkBytes,
            minFreeDiskBytes = minFreeDiskBytesProvider(),
            stagingHeadroomBytes = installerStagingHeadroomBytes,
        )
        var available = freeSpaceProvider(dir).coerceAtLeast(0L)
        if (available < required) {
            val deficit = (required - available).coerceAtLeast(0L)
            val _ = reclaimSpace(deficit)
            available = freeSpaceProvider(dir).coerceAtLeast(0L)
        }
        return if (available < required) {
            UpdateDownloadException.Kind.InsufficientStorage(
                availableBytes = available,
                requiredBytes = required,
            )
        } else {
            null
        }
    }

    private fun Long.toPluralQuantity(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    private fun installOrAskPermission(
        release: ReleaseInfo,
        apk: File,
        userConfirmedInstall: Boolean,
    ) {
        if (!apk.isFile) {
            clearDeferred()
            clearNotificationState()
            _state.value =
                UpdateUiState.Failed(
                    UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_FILE_MISSING)),
                    release,
                )
            return
        }
        if (!userConfirmedInstall || !appInForeground.value) {
            persistDeferred(release)
            _state.value = UpdateUiState.ReadyToInstall(release, apk)
            if (appInForeground.value) {
                clearNotificationState()
            } else if (!doNotDisturb.value && notifyAppUpdates.value) {
                notificationPoster.postReadyToInstall(release)
            }
            return
        }
        clearNotificationState()
        if (canRequestInstall()) {
            val _ = runCatching { launchInstaller(apk) }
                .onSuccess {
                    clearDeferred()
                    _state.value = UpdateUiState.Idle
                }
                .onFailure { e ->
                    val _ = runCatching {
                        Log.w("UpdateController", "Failed to launch update installer (${e::class.java.simpleName}): ${e.message}", e)
                    }
                    val fallbackResId = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_UNKNOWN_ERROR)
                    val localizedDetail = runCatching {
                        val fallback = app.getString(fallbackResId)
                        UiText.DynamicString(ViewerHostBridge.formatExceptionUserFacing(app, e, fallbackMessage = fallback))
                    }.getOrElse {
                        UiText.StringResource(fallbackResId)
                    }
                    _state.value =
                        UpdateUiState.Failed(
                            UiText.StringResource(
                                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_UPDATE_FAILED_OPEN_INSTALLER),
                                localizedDetail,
                            ),
                            release,
                        )
                }
        } else {
            persistDeferred(release)
            _state.value = UpdateUiState.NeedsInstallPermission(release, apk)
        }
    }

    /** Launch the system installer for a verified APK waiting in [UpdateUiState.ReadyToInstall]. */
    fun installReady() {
        val s = _state.value as? UpdateUiState.ReadyToInstall ?: return
        installOrAskPermission(s.release, s.apk, userConfirmedInstall = true)
    }

    /**
     * Triggered when the user taps the update-ready notification. Launches immediately if the app
     * is already in the foreground; otherwise defers until [onAppForegrounded] runs after
     * `MainActivity.onStart()`.
     */
    fun onInstallNotificationTapped() {
        notificationPoster.cancel()
        if (_state.value !is UpdateUiState.ReadyToInstall) {
            pendingInstallFromNotification = false
            return
        }
        if (appInForeground.value) {
            pendingInstallFromNotification = false
            installReady()
        } else {
            pendingInstallFromNotification = true
        }
    }

    /** Called when the app enters the foreground so a tapped notification can launch immediately. */
    fun onAppForegrounded() {
        if (!pendingInstallFromNotification) {
            val _ = restoreDeferredInstall()
            return
        }
        pendingInstallFromNotification = false
        if (appInForeground.value && _state.value is UpdateUiState.ReadyToInstall) {
            installReady()
        }
    }

    /** Send the user to the per-app "Install unknown apps" settings screen. */
    fun openInstallSettings() {
        val _ = runCatching { app.startActivity(UpdateInstaller.unknownSourcesSettingsIntent(app)) }
    }

    /** After returning from Settings: install if the grant landed, otherwise keep explaining. */
    fun retryInstall() {
        val s = _state.value as? UpdateUiState.NeedsInstallPermission ?: return
        if (canRequestInstall()) {
            installOrAskPermission(s.release, s.apk, userConfirmedInstall = true)
        }
    }

    /** "Skip this version": never pop this tag again (a newer tag still pops). */
    fun skip(release: ReleaseInfo) {
        val pendingApk =
            when (val current = _state.value) {
                is UpdateUiState.NeedsInstallPermission -> current.apk
                is UpdateUiState.ReadyToInstall -> current.apk
                else -> null
            }
        clearNotificationState()
        clearDeferred()
        prefs.updateSkippedTag = release.tag
        _state.value = UpdateUiState.Idle
        if (pendingApk != null) {
            val _ = runCatching { pendingApk.delete() }
        }
    }

    /**
     * "Later" / dismiss: close the popup without recording a skip. A verified APK
     * is deferred, not deleted: it stays on disk (persisted by [persistDeferred])
     * and re-surfaces on the next launch/foreground without re-downloading.
     */
    fun dismiss() {
        val current = _state.value
        if (current !is UpdateUiState.Downloading) {
            clearNotificationState()
            _state.value = UpdateUiState.Idle
        }
    }

    /** Retry from a failure: re-download when the failure had a release, else re-check. */
    fun retry() {
        val s = _state.value as? UpdateUiState.Failed ?: return
        val release = s.release
        if (release != null) downloadAndInstall(release) else checkManual()
    }
}

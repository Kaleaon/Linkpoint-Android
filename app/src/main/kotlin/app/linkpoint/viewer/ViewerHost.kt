package app.linkpoint.viewer

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.StatFs
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.CachingHttp
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.StitchKthemeCodec
import app.linkpoint.core.diagnostics.StitchKthemePayload
import app.linkpoint.core.diagnostics.StitchLoopService
import app.linkpoint.core.diagnostics.StitchLoopTelemetryBundle
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.Http
import app.linkpoint.viewer.net.OkHttpViewerHttp
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.LocalUiSounds
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.audio.SoundController
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamingCacheController
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.PaymentTarget
import app.linkpoint.viewer.update.UpdateController
import app.linkpoint.viewer.voice.AndroidWebRtcVoiceEngine
import app.linkpoint.viewer.world.MobileMaterialCompiler
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the login screen shows after an attempt. */
sealed class LoginUi {
    data object Idle : LoginUi()
    data object Working : LoginUi()
    data class NeedsMfa(val message: String) : LoginUi()
    data class Failed(val message: String) : LoginUi()
}

/**
 * Application-scoped owner of the live session, so a rotation or a backgrounded activity does not
 * drop the connection. A foreground service keeps the process alive while logged in.
 */
class ViewerHost(
    private val app: Application,
    val prefs: Prefs = Prefs(app),
    val bugReporter: AutoBugReporter = AutoBugReporter(app, prefs),
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + bugReporter.coroutineExceptionHandler)
    val networkMonitor = BasicNetworkMonitor()
    val errorRecoveryManager = ErrorRecoveryManager(networkMonitor, scope)
    /** GitHub-release self-updater: launch popup + the Settings manual check. */
    val updates: UpdateController by lazy { UpdateController(app, prefs, scope) }
    private val http: Http = OkHttpViewerHttp()
    val hasExternalCacheDir: Boolean get() = app.externalCacheDir != null
    private fun resolveCacheRoot(external: Boolean): File {
        val base = if (external) (app.externalCacheDir ?: app.cacheDir) else app.cacheDir
        return File(base, "linkpoint_cache").apply { mkdirs() }
    }

    lateinit var streamingCache: StreamingCacheController
        private set

    val caches: AssetCacheManager = AssetCacheManager(
        initialRootDir = resolveCacheRoot(prefs.cacheLocationExternal),
        initialTotalLimitBytes = prefs.cacheTotalLimitMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
        externalBytesProvider = { bucket ->
            if (!::streamingCache.isInitialized) 0L
            else when (bucket) {
                CacheBucket.STREAMING -> streamingCache.streamingBytesUsed()
                CacheBucket.DOWNLOADS -> streamingCache.downloadsExtraBytesUsed()
                else -> 0L
            }
        },
        externalClearer = { bucket ->
            if (::streamingCache.isInitialized) {
                when (bucket) {
                    CacheBucket.STREAMING -> streamingCache.clearStreamingCache()
                    CacheBucket.DOWNLOADS -> streamingCache.clearDownloadsExtraCache()
                    else -> Unit
                }
            }
        },
        freeSpaceProvider = { dir ->
            runCatching {
                var target: File? = dir
                while (target != null && !target.exists()) target = target.parentFile
                val path = (target ?: app.cacheDir).absolutePath
                StatFs(path).availableBytes
            }.getOrElse { dir.usableSpace }
        },
    ).also { manager ->
        for (bucket in CacheBucket.entries) {
            manager.setBucketEnabled(bucket, prefs.isCacheBucketEnabled(bucket))
        }
        streamingCache = StreamingCacheController(
            context = app,
            initialRootDir = manager.rootDirectory(),
            initialStreamingLimitBytes = manager.bucketLimitBytes(CacheBucket.STREAMING),
            initialDownloadsLimitBytes = manager.bucketLimitBytes(CacheBucket.DOWNLOADS),
            initialStreamingEnabled = prefs.isCacheBucketEnabled(CacheBucket.STREAMING),
            initialDownloadsEnabled = prefs.isCacheBucketEnabled(CacheBucket.DOWNLOADS),
        )
    }

    /** Cached HTTP GET client for general asset/tile/download traffic. */
    val cachingHttp: Http = CachingHttp(http, caches.downloads)
    val cacheOverview = MutableStateFlow(caches.overview())
    val cacheTotalLimitMb = MutableStateFlow(prefs.cacheTotalLimitMb)
    val savedPasswordCount = MutableStateFlow(prefs.savedPasswordCount())
    val session = ViewerSession(
        http, scope,
        parcelMediaAutoPlayEnabled = { prefs.mediaAutoPlayEnable },
        tentativeAutoPlay = { prefs.mediaTentativeAutoPlay },
        muteCacheStore = prefs.muteCacheStore,
        assetDiskCache = caches.meshesAssets,
    )
    val textures = TextureFetcher(http, scope, { session.capabilities.value["GetTexture"] }, diskCache = caches.textures)
    val sculpts = SculptFetcher(http, scope, { session.capabilities.value["GetTexture"] }, diskCache = caches.meshesAssets)
    val meshes = MeshFetcher(http, scope, { session.capabilities.value.let { it["GetMesh2"] ?: it["GetMesh"] } }, diskCache = caches.meshesAssets)
    /** PBR material assets (design §6, step 3b): fetched by UUID over ViewerAsset, like meshes. */
    val materials = MaterialFetcher(http, scope, { session.capabilities.value["ViewerAsset"] }, diskCache = caches.meshesAssets)
    /** Avatar & Animesh `.anim` keyframe animations fetched via ViewerAsset. */
    val animations = AnimFetcher(http, scope, { session.capabilities.value["ViewerAsset"] }, diskCache = caches.meshesAssets)
    /** Sound assets come from the region's ViewerAsset capability, backed by persistent disk cache. */
    val sounds = SoundFetcher(http, scope, { session.capabilities.value["ViewerAsset"] }, diskCache = caches.sounds)
    /** Native Android WebRTC voice engine wired into `session.voice.engine`. */
    val voiceEngine = AndroidWebRtcVoiceEngine(app)
    /** Unified hardware keyboard (SL defaults) + game controller input controller. */
    val worldInput = WorldInputController(InputConfig.parse(prefs.inputConfigRaw))
    val audioSettings = MutableStateFlow(AudioSettings.load(prefs))
    /** Places object sounds in 3D around the camera or avatar. */
    val soundController = SoundController(app, session, sounds, scope, audioSettings)
    /** The parcel's music stream and audio-only media (Jetpack Media3). */
    val parcelAudio = ParcelAudioPlayer(app, session, prefs, scope, audioSettings, streamingCache)
    /** Local procedural UI & viewer feedback sounds (IM, chat, teleport, shutter). */
    val uiSounds = LocalUiSounds(scope, audioSettings)
    val loginUi = MutableStateFlow<LoginUi>(LoginUi.Idle)

    /** Grid key whose critical login message has actually been shown to the user this session. */
    @Volatile private var criticalMessageSeenGridKey: String? = null
    val customGrids = MutableStateFlow(prefs.loadCustomGrids())
    val contacts = MutableStateFlow(prefs.loadContacts())
    val palette: MutableStateFlow<String> = MutableStateFlow(Palettes.byKey(prefs.paletteKey).key)
    val layout: MutableStateFlow<String> = MutableStateFlow(LayoutPacks.byKey(prefs.layoutKey).key)
    /** Dynamic-sky IBL flag (design §6): on by default; Settings → Graphics toggles it. */
    val dynamicSkyIbl = MutableStateFlow(prefs.dynamicSkyIbl)
    /** Shadow detail (design §6, E-3 spot shadows): 0 None, 1 Sun/Moon, 2 Sun/Moon + Projectors. */
    val shadowDetail = MutableStateFlow(prefs.shadowDetail)
    /** Glow / bloom (design §6, E-5): the viewer's RenderGlow, on by default. */
    val glowOn = MutableStateFlow(prefs.glowOn)
    /** Firestorm-compatible RLVa toggle — strictly OFF by default. */
    val rlvaEnabled = MutableStateFlow(prefs.rlvaEnabled)
    /** Configurable GPU texture VRAM budget in MB (default 256 MB). */
    val vramBudgetMb = MutableStateFlow(prefs.vramBudgetMb)
    /** Max Avatar Complexity (ARC) before JellyDoll silhouette fallback (default 120,000). */
    val maxAvatarComplexity = MutableStateFlow(prefs.maxAvatarComplexity)
    /** Per-avatar JellyDoll / Always-Render overrides. */
    val avatarOverrides = MutableStateFlow<Map<UUID, AvatarRenderOverride>>(emptyMap())
    /** OpenXR-ready stereoscopic side-by-side preview toggle. */
    val stereoPreviewEnabled = MutableStateFlow(prefs.stereoPreviewEnabled)
    /** Hardware GPU bone skinning toggle (default on). */
    val gpuSkinningEnabled = MutableStateFlow(prefs.gpuSkinningEnabled)
    /** Sun/Moon shadow map resolution multiplier (0.5x..1.5x). */
    val shadowResolutionScale = MutableStateFlow(prefs.shadowResolutionScale)
    /** OpenXR interpupillary distance in millimeters (55..74 mm). */
    val xrIpdMm = MutableStateFlow(prefs.xrIpdMm)
    /** Hardware IMU head tracking toggle for OpenXR / stereo mode. */
    val xrHeadTrackingEnabled = MutableStateFlow(prefs.xrHeadTrackingEnabled)
    /** Active 3D in-world Area Search beacon, or null when cleared. */
    val activeBeacon = MutableStateFlow<WorldBeacon?>(null)
    /** Saved Phototools camera bookmarks. */
    val cameraBookmarks = MutableStateFlow<List<CameraBookmark>>(emptyList())
    /** One-shot camera focus target requested by Area Search or WorldActionSheet. */
    val focusCameraTarget = MutableStateFlow<Vec3?>(null)
    /** Quick-touch mode toggle: short 3D taps send ObjectGrab/ObjectDeGrab directly instead of opening the sheet. */
    val quickTouchEnabled = MutableStateFlow(prefs.quickTouchEnabled)
    /** Debug builds only: a tab to switch to (set by an intent extra). */
    val debugTab = MutableStateFlow<String?>(null)
    /** Set when the resident picks someone to message; the chat screen opens that conversation. */
    val imTarget = MutableStateFlow<Pair<UUID, String>?>(null)
    /** Active resident or in-world object L$ payment modal target, or null when closed. */
    val paymentTarget = MutableStateFlow<PaymentTarget?>(null)
    /** Set when the resident opens a group chat from Groups; the chat screen switches to Groups and starts the session. */
    val groupTarget = MutableStateFlow<Pair<UUID, String>?>(null)
    /** External SLurl destination waiting to prefill LoginScreen's start location when disconnected. */
    val pendingLoginDestination = MutableStateFlow<SlurlDestination?>(null)
    /** External SLurl destination awaiting explicit resident confirmation before teleporting in-session. */
    val pendingTeleportPrompt = MutableStateFlow<SlurlDestination?>(null)

    init {
        session.voice.engine = voiceEngine
        session.setRlvaEnabled(prefs.rlvaEnabled)
        worldInput.refreshConnectedGamepads()
        bugReporter.contextProvider = {
            AutoBugReporter.SessionContextSnapshot(
                regionName = session.region.value?.name ?: "—",
                connectionState = session.state.value.name,
                layoutPack = layout.value,
                palette = palette.value,
                telemetryLines = errorRecoveryManager.telemetryLogs.value.take(20).map {
                    "[${it.code}] ${it.category}: ${it.message}"
                },
            )
        }
        // Automatically capture breadcrumbs and non-fatal errors from session & recovery pipelines.
        scope.launch {
            session.state.collect { st ->
                bugReporter.recordBreadcrumb("session", "Connection state -> ${st.name}")
                if (st == ConnectionState.DISCONNECTED) {
                    pendingTeleportPrompt.value = null
                    paymentTarget.value = null
                    groupTarget.value = null
                }
            }
        }
        scope.launch {
            session.region.collect { r ->
                if (r != null) bugReporter.recordBreadcrumb("region", "Entered region ${r.name}")
            }
        }
        scope.launch {
            session.notices.collect { notice ->
                when (notice) {
                    is ViewerNotice.Error -> {
                        uiSounds.play(UiSoundEffect.ALERT)
                        bugReporter.captureEvent(
                            severity = BugReportSeverity.NON_FATAL_ERROR,
                            title = "Session error: ${notice.text.take(80)}",
                            message = notice.text,
                        )
                    }
                    is ViewerNotice.Disconnected -> bugReporter.recordBreadcrumb("session", "Disconnected: ${notice.reason}")
                    is ViewerNotice.Teleport -> {
                        uiSounds.play(UiSoundEffect.TELEPORT)
                        bugReporter.recordBreadcrumb("teleport", "Teleport notice: ${notice.text}")
                    }
                }
            }
        }
        scope.launch {
            errorRecoveryManager.activeError.collect { err ->
                if (err != null) {
                    bugReporter.captureEvent(
                        severity = BugReportSeverity.NETWORK_ERROR,
                        title = "[${err.code}] ${err.category}: ${err.message.take(72)}",
                        message = err.message,
                        details = "attempts=${err.attempts}; details=${err.details ?: emptyMap<String, String>()}",
                    )
                }
            }
        }
        // Keep ViewerService foreground type synchronized with live WebRTC voice & parcel media playback.
        scope.launch {
            kotlinx.coroutines.flow.combine(session.voice.state, parcelAudio.state) { vs, pa -> vs to pa }
                .collect { (vs, pa) ->
                    bugReporter.recordBreadcrumb("voice", "Voice=${vs.name} Music=${pa.music.name}")
                    if (session.state.value == ConnectionState.CONNECTED) {
                        val voiceActive = vs == VoiceSessionState.CONNECTED || vs == VoiceSessionState.CONNECTING
                        val mediaActive = pa.isAnyStreamActive
                        withContext(Dispatchers.Main) {
                            val intent = Intent(app, ViewerService::class.java)
                                .putExtra(ViewerService.EXTRA_VOICE_ACTIVE, voiceActive)
                                .putExtra(ViewerService.EXTRA_MEDIA_ACTIVE, mediaActive)
                                .putExtra(ViewerService.EXTRA_NOW_PLAYING, pa.nowPlayingBanner)
                            runCatching { ContextCompat.startForegroundService(app, intent) }
                        }
                    }
                }
        }
    }

    fun login(
        grid: Grid,
        name: String,
        password: String,
        remember: Boolean,
        start: String,
        mfaToken: String,
        savePassword: Boolean = prefs.savePasswordEnabled,
        tosAccepted: Boolean = prefs.tosAccepted(grid.key),
    ) {
        if (loginUi.value is LoginUi.Working || session.state.value != ConnectionState.DISCONNECTED) return
        // TPV compliance: never assert agree_to_tos on the user's behalf. The login screen
        // presents the grid's Terms of Service and collects explicit acceptance first.
        if (!tosAccepted) {
            loginUi.value = LoginUi.Failed(
                "Please read and accept ${grid.label}'s Terms of Service on the login screen before logging in.",
            )
            return
        }
        loginUi.value = LoginUi.Working
        scope.launch {
            try {
                val req = LoginRequest(
                    grid = grid, username = name, password = password, start = start, mfaToken = mfaToken,
                    mfaHash = prefs.mfaHash(grid.key, name), deviceId = prefs.deviceId,
                    platformVersion = "Android ${Build.VERSION.RELEASE}",
                    // The real CI-stamped build version, so the grid sees the actual build.
                    viewerVersion = BuildConfig.VERSION_NAME,
                    tosAccepted = true,
                    criticalRead = criticalMessageSeenGridKey == grid.key,
                )
                val result = LoginClient.login(http, req)
                result.mfaHash?.let { if (remember) prefs.saveMfaHash(grid.key, name, it) }
                prefs.gridKey = grid.key
                prefs.remember = remember
                prefs.savePasswordEnabled = savePassword
                prefs.startLocation = start
                prefs.rememberedName = if (remember) name else ""
                if (savePassword && remember) {
                    prefs.savePassword(grid.key, name, password)
                } else {
                    prefs.clearSavedPassword(grid.key, name)
                }
                savedPasswordCount.value = prefs.savedPasswordCount()
                session.voice.gridKey = grid.key
                session.connect(result)
                loginUi.value = LoginUi.Idle
                withContext(Dispatchers.Main) { ContextCompat.startForegroundService(app, Intent(app, ViewerService::class.java)) }
            } catch (e: LoginFailure) {
                // A critical-message refusal has now actually displayed the grid's message to
                // the user (LoginUi.Failed shows it), so the next attempt for this grid may
                // honestly assert read_critical.
                if (e.code == "critical_message") criticalMessageSeenGridKey = grid.key
                loginUi.value = if (e.mfaRequired) LoginUi.NeedsMfa(e.message) else LoginUi.Failed(e.message)
            } catch (e: IllegalArgumentException) {
                loginUi.value = LoginUi.Failed(e.message ?: "Check the details you entered")
            } catch (e: Exception) {
                loginUi.value = LoginUi.Failed("Could not connect: ${e.message ?: e::class.simpleName}")
            }
        }
    }

    fun clearSavedPasswordFor(gridKey: String, name: String) {
        prefs.clearSavedPassword(gridKey, name)
        savedPasswordCount.value = prefs.savedPasswordCount()
    }

    fun clearAllSavedPasswords() {
        prefs.clearAllSavedPasswords()
        savedPasswordCount.value = prefs.savedPasswordCount()
    }

    fun refreshCacheOverview() {
        scope.launch(Dispatchers.IO) {
            cacheOverview.value = caches.overview()
        }
    }

    fun setCacheTotalLimitMb(limitMb: Int) {
        prefs.cacheTotalLimitMb = limitMb
        val applied = prefs.cacheTotalLimitMb
        cacheTotalLimitMb.value = applied
        scope.launch(Dispatchers.IO) {
            caches.setTotalLimitMb(applied)
            val needsStreamReset = streamingCache.streamingBytesUsed() > caches.bucketLimitBytes(CacheBucket.STREAMING)
            if (needsStreamReset) {
                withContext(Dispatchers.Main) { parcelAudio.releaseActivePlayersForCacheReset() }
            }
            streamingCache.reconfigure(
                newRootDir = caches.rootDirectory(),
                newStreamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING),
                newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING),
                newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
            )
            caches.enforceGlobalBudget()
            cacheOverview.value = caches.overview()
            if (needsStreamReset) {
                withContext(Dispatchers.Main) { parcelAudio.reconnectActiveStreams() }
            }
        }
    }

    fun setCacheLocationExternal(external: Boolean) {
        val effectiveExternal = external && hasExternalCacheDir
        prefs.cacheLocationExternal = effectiveExternal
        scope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { parcelAudio.releaseActivePlayersForCacheReset() }
            val newRoot = resolveCacheRoot(effectiveExternal)
            streamingCache.clearStreamingCache()
            streamingCache.clearDownloadsExtraCache()
            caches.configureLocation(newRoot, isExternal = effectiveExternal, clearOldLocation = true)
            streamingCache.reconfigure(
                newRootDir = newRoot,
                newStreamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING),
                newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING),
                newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
            )
            cacheOverview.value = caches.overview()
            withContext(Dispatchers.Main) { parcelAudio.reconnectActiveStreams() }
        }
    }

    fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean) {
        prefs.setCacheBucketEnabled(bucket, enabled)
        scope.launch(Dispatchers.IO) {
            if (bucket == CacheBucket.STREAMING && !enabled) {
                withContext(Dispatchers.Main) { parcelAudio.releaseActivePlayersForCacheReset() }
            }
            caches.setBucketEnabled(bucket, enabled)
            streamingCache.reconfigure(
                newRootDir = caches.rootDirectory(),
                newStreamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING),
                newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING),
                newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
            )
            caches.enforceGlobalBudget()
            cacheOverview.value = caches.overview()
            if (bucket == CacheBucket.STREAMING && !enabled) {
                withContext(Dispatchers.Main) { parcelAudio.reconnectActiveStreams() }
            }
        }
    }

    fun clearCacheBucket(bucket: CacheBucket) {
        scope.launch(Dispatchers.IO) {
            if (bucket == CacheBucket.STREAMING) {
                withContext(Dispatchers.Main) { parcelAudio.releaseActivePlayersForCacheReset() }
            }
            caches.clearBucket(bucket)
            cacheOverview.value = caches.overview()
            if (bucket == CacheBucket.STREAMING) {
                withContext(Dispatchers.Main) { parcelAudio.reconnectActiveStreams() }
            }
        }
    }

    fun clearAllCaches() {
        scope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { parcelAudio.releaseActivePlayersForCacheReset() }
            caches.clearAll()
            cacheOverview.value = caches.overview()
            withContext(Dispatchers.Main) { parcelAudio.reconnectActiveStreams() }
        }
    }

    fun logout() {
        scope.launch {
            activeBeacon.value = null
            paymentTarget.value = null
            pendingTeleportPrompt.value = null
            session.logout()
            app.stopService(Intent(app, ViewerService::class.java))
        }
    }

    fun openPaymentModal(target: PaymentTarget) {
        paymentTarget.value = target
    }

    fun dismissPaymentModal() {
        paymentTarget.value = null
    }

    /**
     * Handles an external `ACTION_VIEW` SLurl deep link (`secondlife://`, `sl://`, `hop://`,
     * `maps.secondlife.com/secondlife/`). Prefills the login start location when disconnected,
     * or queues a confirmation dialog before triggering an in-session teleport when connected.
     */
    fun handleExternalSlurl(rawUri: String): Boolean {
        val dest = SlurlParser.parseUrl(rawUri) ?: return false
        bugReporter.recordBreadcrumb("slurl", "External SLurl received: ${dest.toDisplayLabel()}")
        return when (session.state.value) {
            ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> {
                SlurlParser.matchKnownGridKey(dest.gridHost)?.let { prefs.gridKey = it }
                prefs.startLocation = dest.toStartLocationUri()
                pendingLoginDestination.value = dest
                true
            }
            ConnectionState.CONNECTING, ConnectionState.CONNECTED -> {
                pendingTeleportPrompt.value = dest
                true
            }
        }
    }

    fun consumePendingLoginDestination() {
        pendingLoginDestination.value = null
    }

    fun dismissPendingTeleport() {
        pendingTeleportPrompt.value = null
    }

    fun confirmPendingTeleport() {
        val dest = pendingTeleportPrompt.value ?: return
        pendingTeleportPrompt.value = null
        scope.launch {
            runCatching {
                session.teleport(dest.region, dest.x.toFloat(), dest.y.toFloat(), dest.z.toFloat())
            }
        }
    }

    fun setAudio(change: (AudioSettings) -> AudioSettings) {
        val n = change(audioSettings.value)
        prefs.masterMuted = n.masterMuted
        prefs.masterVolume = n.masterVolume
        prefs.soundOn = n.soundOn
        prefs.soundVolume = n.soundVolume
        prefs.musicOn = n.musicOn
        prefs.musicVolume = n.musicVolume
        prefs.mediaOn = n.mediaOn
        prefs.mediaVolume = n.mediaVolume
        prefs.uiSoundsOn = n.uiSoundsOn
        prefs.uiSoundsVolume = n.uiSoundsVolume
        prefs.earsAtCamera = n.earsAtCamera
        audioSettings.value = n
    }

    fun setPalette(key: String) {
        val resolved = Palettes.byKey(key).key
        prefs.paletteKey = resolved
        palette.value = resolved
    }

    fun setLayout(key: String) {
        val resolved = LayoutPacks.byKey(key).key
        prefs.layoutKey = resolved
        layout.value = resolved
    }

    fun setDynamicSkyIbl(on: Boolean) { prefs.dynamicSkyIbl = on; dynamicSkyIbl.value = on }
    fun setShadowDetail(v: Int) { prefs.shadowDetail = v; shadowDetail.value = prefs.shadowDetail }
    fun setGlowOn(on: Boolean) { prefs.glowOn = on; glowOn.value = on }

    fun setRlvaEnabled(on: Boolean) {
        prefs.rlvaEnabled = on
        rlvaEnabled.value = on
        session.setRlvaEnabled(on)
    }

    fun setVramBudgetMb(mb: Int) {
        prefs.vramBudgetMb = mb
        vramBudgetMb.value = prefs.vramBudgetMb
    }

    fun setMaxAvatarComplexity(arc: Int) {
        prefs.maxAvatarComplexity = arc
        maxAvatarComplexity.value = prefs.maxAvatarComplexity
    }

    fun setAvatarOverride(avatarId: UUID, override: AvatarRenderOverride) {
        avatarOverrides.update { map ->
            if (override == AvatarRenderOverride.AUTO) map - avatarId else map + (avatarId to override)
        }
    }

    fun setStereoPreviewEnabled(on: Boolean) {
        prefs.stereoPreviewEnabled = on
        stereoPreviewEnabled.value = on
    }

    fun setGpuSkinningEnabled(on: Boolean) {
        prefs.gpuSkinningEnabled = on
        gpuSkinningEnabled.value = on
    }

    fun setShadowResolutionScale(scale: Float) {
        prefs.shadowResolutionScale = scale
        shadowResolutionScale.value = prefs.shadowResolutionScale
    }

    fun setXrIpdMm(mm: Float) {
        prefs.xrIpdMm = mm
        xrIpdMm.value = prefs.xrIpdMm
    }

    fun setXrHeadTrackingEnabled(on: Boolean) {
        prefs.xrHeadTrackingEnabled = on
        xrHeadTrackingEnabled.value = on
    }

    suspend fun fetchGridLiveInfo(grid: Grid): GridLiveInfo = withContext(Dispatchers.IO) {
        GridInfoClient.fetchLiveInfo(http, grid)
    }

    suspend fun addCustomGrid(rawUri: String, customLabel: String = ""): Grid = withContext(Dispatchers.IO) {
        val grid = LoginClient.resolveCustomGrid(http, rawUri, customLabel)
        val updated = prefs.addCustomGrid(grid)
        customGrids.value = updated
        prefs.gridKey = grid.key
        grid
    }

    fun deleteCustomGrid(key: String) {
        val updated = prefs.removeCustomGrid(key)
        customGrids.value = updated
        savedPasswordCount.value = prefs.savedPasswordCount()
    }

    fun setActiveBeacon(beacon: WorldBeacon?) {
        activeBeacon.value = beacon
    }

    fun setQuickTouchEnabled(enabled: Boolean) {
        prefs.quickTouchEnabled = enabled
        quickTouchEnabled.value = enabled
    }

    fun addCameraBookmark(bookmark: CameraBookmark) {
        cameraBookmarks.update { list -> list.filterNot { it.name == bookmark.name } + bookmark }
    }

    fun removeCameraBookmark(name: String) {
        cameraBookmarks.update { list -> list.filterNot { it.name == name } }
    }

    fun updateInputConfig(newConfig: InputConfig) {
        prefs.inputConfigRaw = newConfig.serialize()
        worldInput.updateConfig(newConfig)
    }

    fun saveContact(c: Contact) {
        val list = contacts.value.filterNot { it.id == c.id } + c
        contacts.value = list; prefs.saveContacts(list)
    }

    fun deleteContact(id: String) {
        val list = contacts.value.filterNot { it.id == id }
        contacts.value = list; prefs.saveContacts(list)
    }

    /**
     * Scans all currently loaded 3D meshes, sculpts, and scene objects for reversed normals,
     * inverted UV coordinates, and negative scaling issues.
     */
    fun scanLoaded3DMeshes(
        includePrimsAndAvatar: Boolean = true,
    ): SceneMeshScanSummary {
        val propsByUuid = session.objectProperties.value
        val namesByLocalId = session.scene.snapshot().mapNotNull { obj ->
            val name = obj.fullId?.let { propsByUuid[it]?.name }?.takeIf { it.isNotBlank() }
            if (name != null) obj.localId to name else null
        }.toMap()
        val summary = MeshAssetDiagnostics.scanSceneAndLoadedAssets(
            scene = session.scene,
            meshFetcher = meshes,
            sculptFetcher = sculpts,
            objectNames = namesByLocalId,
            includePrimsAndAvatar = includePrimsAndAvatar,
        )
        bugReporter.recordBreadcrumb(
            "mesh_scan",
            "Scanned ${summary.totalAssetsScanned} 3D assets: ${summary.flaggedCount} flagged " +
                "(revNormals=${summary.reversedNormalsCount}, invUV=${summary.invertedUvsCount}, negScale=${summary.negativeScalingCount})",
        )
        return summary
    }

    /**
     * Builds the Stitch-compatible Ktheme token payload for the currently active Palette × Layout Pack.
     */
    fun buildActiveKthemePayload(): StitchKthemePayload {
        val activePal = Palettes.byKey(palette.value)
        val activeLay = LayoutPacks.byKey(layout.value)
        return StitchKthemeCodec.buildPayload(
            key = activePal.key,
            name = activePal.name,
            light = activePal.light,
            note = activePal.note,
            pairedLayoutKey = activeLay.key,
            colorMap = activePal.c,
        )
    }

    fun exportActiveKthemeJson(): String =
        StitchKthemeCodec.exportKthemeJson(buildActiveKthemePayload())

    /**
     * Builds a complete, sanitized [StitchLoopTelemetryBundle] for `https://stitch.google.com/loop/`
     * covering live crashes, 3D mesh/shader integrity, WCAG contrast matrix, and Ktheme tokens.
     */
    fun buildStitchLoopBundle(
        lastMeshScan: SceneMeshScanSummary? = null,
    ): StitchLoopTelemetryBundle {
        val meshSummary = lastMeshScan ?: scanLoaded3DMeshes(includePrimsAndAvatar = true)
        val ov = cacheOverview.value
        return StitchLoopService.buildBundle(
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            filamentVersion = MobileMaterialCompiler.FILAMENT_VERSION,
            activeLayoutPack = layout.value,
            activePalette = palette.value,
            totalLayoutPacks = LayoutPacks.ALL.size,
            totalPalettes = Palettes.ALL.size,
            connectionState = session.state.value.name,
            regionName = session.region.value?.name ?: "—",
            capabilitiesCount = session.capabilities.value.size,
            cacheUsedBytes = ov.totalBytesUsed,
            cacheLimitBytes = ov.totalLimitBytes,
            bugReports = bugReporter.reports.value,
            materialRecords = MobileMaterialCompiler.records.value,
            meshScan = meshSummary,
            activeKtheme = buildActiveKthemePayload(),
        )
    }

    /**
     * Copies the sanitized Stitch Loop telemetry brief & JSON bundle to the clipboard and launches
     * `https://stitch.google.com/loop/` in the browser.
     */
    fun openStitchLoop(
        ctx: android.content.Context,
        bundle: StitchLoopTelemetryBundle = buildStitchLoopBundle(),
    ) {
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        cm?.setPrimaryClip(
            android.content.ClipData.newPlainText(
                "Linkpoint Stitch Loop Bundle",
                StitchLoopService.toMarkdown(bundle) + "\n\n```json\n" + StitchLoopService.toJson(bundle) + "\n```",
            ),
        )
        val launchUrl = StitchLoopService.buildStitchLoopLaunchUrl(bundle)
        bugReporter.recordBreadcrumb("stitch_loop", "Launched Stitch Loop (${bundle.appVersion} / ${bundle.versionCode})")
        val intent = Intent(Intent.ACTION_VIEW, launchUrl.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }
    }
}

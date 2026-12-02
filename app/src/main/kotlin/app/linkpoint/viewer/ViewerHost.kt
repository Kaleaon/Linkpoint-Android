package app.linkpoint.viewer

import android.app.Application
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.diagnostics.BugReportSeverity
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
import app.linkpoint.core.net.UrlConnectionHttp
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
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.PaymentTarget
import app.linkpoint.viewer.voice.AndroidWebRtcVoiceEngine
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
    private val http = UrlConnectionHttp()
    val session = ViewerSession(
        http, scope,
        parcelMediaAutoPlayEnabled = { prefs.mediaAutoPlayEnable },
        tentativeAutoPlay = { prefs.mediaTentativeAutoPlay },
        muteCacheStore = prefs.muteCacheStore,
    )
    val textures = TextureFetcher(http, scope, { session.capabilities.value["GetTexture"] })
    val sculpts = SculptFetcher(http, scope, { session.capabilities.value["GetTexture"] })
    val meshes = MeshFetcher(http, scope, { session.capabilities.value.let { it["GetMesh2"] ?: it["GetMesh"] } })
    /** PBR material assets (design §6, step 3b): fetched by UUID over ViewerAsset, like meshes. */
    val materials = MaterialFetcher(http, scope, { session.capabilities.value["ViewerAsset"] })
    /** Avatar & Animesh `.anim` keyframe animations fetched via ViewerAsset. */
    val animations = AnimFetcher(http, scope, { session.capabilities.value["ViewerAsset"] })
    /** Sound assets come from the region's ViewerAsset capability. */
    val sounds = SoundFetcher(http, scope, { session.capabilities.value["ViewerAsset"] })
    /** Native Android WebRTC voice engine wired into `session.voice.engine`. */
    val voiceEngine = AndroidWebRtcVoiceEngine(app)
    /** Unified hardware keyboard (SL defaults) + game controller input controller. */
    val worldInput = WorldInputController(InputConfig.parse(prefs.inputConfigRaw))
    val audioSettings = MutableStateFlow(AudioSettings.load(prefs))
    /** Places object sounds in 3D around the camera or avatar. */
    val soundController = SoundController(app, session, sounds, scope, audioSettings)
    /** The parcel's music stream and audio-only media (Jetpack Media3). */
    val parcelAudio = ParcelAudioPlayer(app, session, prefs, scope, audioSettings)
    /** Local procedural UI & viewer feedback sounds (IM, chat, teleport, shutter). */
    val uiSounds = LocalUiSounds(scope, audioSettings)
    val loginUi = MutableStateFlow<LoginUi>(LoginUi.Idle)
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
    /** Debug builds only: a tab to switch to (set by an intent extra). */
    val debugTab = MutableStateFlow<String?>(null)
    /** Set when the resident picks someone to message; the chat screen opens that conversation. */
    val imTarget = MutableStateFlow<Pair<UUID, String>?>(null)
    /** Active resident or in-world object L$ payment modal target, or null when closed. */
    val paymentTarget = MutableStateFlow<PaymentTarget?>(null)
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

    fun login(grid: Grid, name: String, password: String, remember: Boolean, start: String, mfaToken: String) {
        if (loginUi.value is LoginUi.Working || session.state.value != ConnectionState.DISCONNECTED) return
        loginUi.value = LoginUi.Working
        scope.launch {
            try {
                val req = LoginRequest(
                    grid = grid, username = name, password = password, start = start, mfaToken = mfaToken,
                    mfaHash = prefs.mfaHash(grid.key, name), deviceId = prefs.deviceId,
                    platformVersion = "Android ${Build.VERSION.RELEASE}",
                )
                val result = LoginClient.login(http, req)
                result.mfaHash?.let { if (remember) prefs.saveMfaHash(grid.key, name, it) }
                prefs.gridKey = grid.key; prefs.remember = remember; prefs.startLocation = start
                prefs.rememberedName = if (remember) name else ""
                session.voice.gridKey = grid.key
                session.connect(result)
                loginUi.value = LoginUi.Idle
                withContext(Dispatchers.Main) { ContextCompat.startForegroundService(app, Intent(app, ViewerService::class.java)) }
            } catch (e: LoginFailure) {
                loginUi.value = if (e.mfaRequired) LoginUi.NeedsMfa(e.message) else LoginUi.Failed(e.message)
            } catch (e: IllegalArgumentException) {
                loginUi.value = LoginUi.Failed(e.message ?: "Check the details you entered")
            } catch (e: Exception) {
                loginUi.value = LoginUi.Failed("Could not connect: ${e.message ?: e::class.simpleName}")
            }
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
    }

    fun setActiveBeacon(beacon: WorldBeacon?) {
        activeBeacon.value = beacon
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
}

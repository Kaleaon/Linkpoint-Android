package app.linkpoint.viewer

import app.linkpoint.core.classifyDeviceTier
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

internal class ViewerHostRenderBackendCoordinator(
    private val runtime: ViewerHostRuntime,
) {
    private val host: ViewerHost get() = runtime.host
    private val app get() = runtime.app
    private val prefs get() = runtime.prefs
    private val scope get() = runtime.scope
    private val _deviceHardwareProfile get() = runtime._deviceHardwareProfile
    private val deviceTier get() = runtime.deviceTier
    private val renderBackendProbeDispatcher get() = runtime.renderBackendProbeDispatcher

    /**
     * Non-null when a previous process died mid-Filament-OpenGL-ES-attempt (or
     * with a legacy 2-part non-Vulkan marker): the persisted backend is reverted
     * to Lumiya GLES and a persistent crash-recovery notice is recorded in
     * [Prefs.renderCrashRecoveryNotice]. When the interrupted attempt used
     * Vulkan, [ViewerHost.recoverInterruptedRenderAttempt] instead latches Auto mode to
     * Filament OpenGL ES first and returns `null`.
     */
    private val interruptedRenderAttemptApi: FilamentGraphicsApi? =
        ViewerHost.recoverInterruptedRenderAttempt(
            prefs = prefs,
            currentAppVersion = RenderBackendProbe.currentAppVersionToken(app),
        )

    /** Active 3D rendering backend (Filament PBR or Lumiya-inspired OpenGL ES 3.0/2.0). */
    val renderEngineBackend = MutableStateFlow(
        RenderEngineBackend.byKey(prefs.renderEngineBackendKey).also { backend ->
            if (backend == RenderEngineBackend.FILAMENT && prefs.renderCrashRecoveryNotice.isNotEmpty()) {
                prefs.renderCrashRecoveryNotice = ""
            }
        },
    )

    /** Selected Filament graphics API preference (Auto, Vulkan, or OpenGL ES). */
    val filamentGraphicsApi = MutableStateFlow(
        FilamentGraphicsApi.byKey(prefs.filamentGraphicsApiKey),
    )

    /** Monotonic nonce incremented when the user explicitly retries Filament/Vulkan after a latch or revert. */
    val renderEngineRetryNonce = MutableStateFlow(0)

    /** Live 3D render engine capability probe & Filament -> OpenGL ES auto-fallback state. */
    val renderBackendStatus = MutableStateFlow(
        RenderBackendProbe.detectDeviceGlEsVersion(app).let { (major, minor) ->
            val capability = RenderBackendProbe.detectDeviceVulkanCapability(app, allowEglProbe = false)
            val recoveredApi = interruptedRenderAttemptApi ?: if (renderEngineBackend.value == RenderEngineBackend.OPENGL_ES) {
                RenderBackendProbe.decodeCrashRecoveryNotice(prefs.renderCrashRecoveryNotice)
            } else {
                null
            }
            if (recoveredApi != null) {
                RenderBackendProbe.buildCrashRecoveryFallback(
                    apiPreference = recoveredApi,
                    glesMajor = major,
                    glesMinor = minor,
                    vulkanCapability = capability,
                )
            } else {
                RenderBackendProbe.evaluatePreFlight(
                    requested = renderEngineBackend.value,
                    glesMajor = major,
                    glesMinor = minor,
                    filamentApiPreference = filamentGraphicsApi.value,
                    vulkanCapability = capability,
                    vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
                )
            }
        },
    )

    /**
     * Record that a Filament engine attempt is starting, synchronously, so a
     * native crash during engine creation is detected at next launch and either
     * steps Vulkan down to Filament OpenGL ES with a fallback latch or
     * auto-reverts to Lumiya GLES (see [interruptedRenderAttemptApi]).
     */
    fun beginRenderAttempt(resolvedApi: FilamentBackendApi?) {
        with(host) {
            if (renderEngineBackend.value == RenderEngineBackend.FILAMENT) {
                prefs.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(
                    apiPreference = filamentGraphicsApi.value,
                    resolvedApi = resolvedApi,
                )
            }
        }
    }

    /** Clear the render-attempt marker once any engine is ready (success or fallback). */
    fun completeRenderAttempt() {
        with(host) {
            if (prefs.renderAttemptMarker.isNotEmpty()) {
                prefs.renderAttemptMarker = ""
            }
        }
    }

    fun setRenderEngineBackend(backend: RenderEngineBackend) {
        with(host) {
            if (backend != RenderEngineBackend.FILAMENT) {
                completeRenderAttempt()
            }
            if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
                prefs.renderCrashRecoveryNotice = ""
            }
            prefs.renderEngineBackendKey = backend.key
            renderEngineBackend.value = backend
            val cur = renderBackendStatus.value
            renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = backend,
                glesMajor = cur.detectedGlesMajor,
                glesMinor = cur.detectedGlesMinor,
                filamentApiPreference = filamentGraphicsApi.value,
                vulkanCapability = cur.vulkanCapability,
                vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
            )
        }
    }

    fun setFilamentGraphicsApi(api: FilamentGraphicsApi) {
        with(host) {
            if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
                prefs.renderCrashRecoveryNotice = ""
            }
            prefs.filamentGraphicsApiKey = api.key
            filamentGraphicsApi.value = api
            val cur = renderBackendStatus.value
            renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = renderEngineBackend.value,
                glesMajor = cur.detectedGlesMajor,
                glesMinor = cur.detectedGlesMinor,
                filamentApiPreference = api,
                vulkanCapability = cur.vulkanCapability,
                vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
            )
        }
    }

    fun updateRenderBackendStatus(status: RenderBackendStatus) {
        with(host) {
            renderBackendStatus.update { current ->
                RenderBackendProbe.mergeRenderBackendStatus(
                    current = current,
                    incoming = status,
                )
            }
        }
    }

    fun refreshRenderBackendCapabilityAsync(): Job = with(host) {
        scope.launch(
            renderBackendProbeDispatcher,
        ) {
            try {
                refreshRenderBackendCapability()
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                runtime.renderBackendProbeFailure = t
                throw t
            }
        }
    }

    private fun refreshRenderBackendCapability() {
        with(host) {
            val (major, minor) = RenderBackendProbe.detectDeviceGlEsVersion(app)
            val vulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(
                context = app,
                allowEglProbe = true,
                prefs = prefs,
            )
            renderBackendStatus.update { current ->
                RenderBackendProbe.mergeAsyncCapabilityRefresh(
                    current = current,
                    requestedBackend = renderEngineBackend.value,
                    filamentApiPreference = filamentGraphicsApi.value,
                    glesMajor = major,
                    glesMinor = minor,
                    vulkanCapability = vulkanCapability,
                    vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
                )
            }
            val probedRenderer = vulkanCapability.gpuRenderer.trim()
            val updatedProfile = _deviceHardwareProfile.updateAndGet { current ->
                current.copy(
                    glesMajor = if (major > 0) major else current.glesMajor,
                    glesMinor = if (major > 0) minor else current.glesMinor,
                    vulkanSupported = vulkanCapability.supported || current.vulkanSupported,
                    vulkanMajor = if (vulkanCapability.major > 0) vulkanCapability.major else current.vulkanMajor,
                    vulkanMinor = if (vulkanCapability.minor > 0) vulkanCapability.minor else current.vulkanMinor,
                    gpuRenderer = probedRenderer.ifBlank { current.gpuRenderer },
                )
            }
            if (probedRenderer.isNotBlank()) {
                val resolvedTier = classifyDeviceTier(updatedProfile)
                if (resolvedTier != deviceTier) {
                    applyRuntimeDeviceTierReclassification(resolvedTier, updatedProfile)
                }
            }
        }
    }

    fun dismissRenderFallbackNotice() {
        with(host) {
            val cur = renderBackendStatus.value
            if (!cur.noticeDismissed) {
                renderBackendStatus.value = cur.copy(noticeDismissed = true)
            }
        }
    }
}

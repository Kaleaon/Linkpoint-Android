package app.linkpoint.macrobenchmark

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Point
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.linkpoint.core.DeviceTierThresholds
import java.net.URLEncoder

internal enum class BenchmarkBackend(
    val argValue: String,
    val renderEngineKey: String,
    val filamentApiKey: String? = null,
) {
    FILAMENT("filament", renderEngineKey = "filament", filamentApiKey = "opengl_es"),
    FILAMENT_VULKAN("filament_vulkan", renderEngineKey = "filament", filamentApiKey = "vulkan"),
    OPENGL_ES("opengl_es", renderEngineKey = "opengl_es"),
    ;

    companion object {
        fun parseOrNull(raw: String?): BenchmarkBackend? {
            val normalized = raw?.trim()?.lowercase()?.replace('-', '_')?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.argValue == normalized }
        }
    }
}

internal enum class BenchmarkFilamentApi(val argValue: String) {
    AUTO("auto"),
    VULKAN("vulkan"),
    OPENGL_ES("opengl_es"),
    ;

    companion object {
        fun parseOrNull(raw: String?): BenchmarkFilamentApi? {
            val normalized = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.argValue == normalized }
        }
    }
}

internal data class VulkanHardwareProbeResult(
    val isSoftwareEmulator: Boolean,
    val isVulkan11OrHigher: Boolean,
    val hardwareLevel: Int,
    val isDenylisted: Boolean,
    val deviceModel: String,
    val board: String,
) {
    val isHardwareVulkan11Supported: Boolean
        get() = !isSoftwareEmulator && isVulkan11OrHigher && hardwareLevel >= 0 && !isDenylisted
}

internal enum class BenchmarkWorkload(val argValue: String) {
    LOCAL("local"),
    SPARSE_BASELINE("sparse-baseline"),
    DENSE_PBR("dense-pbr"),
    CROWDED_AVATARS("crowded-avatars"),
    TELEPORT_CHURN("teleport-churn"),
    HEAVY_COMBINED("heavy-combined"),
    REGION_CROSSING("region-crossing"),
    ;

    companion object {
        fun parseOrNull(raw: String?): BenchmarkWorkload? {
            val normalized = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.argValue == normalized }
        }
    }
}

internal enum class BenchmarkSuiteTier(val argValue: String) {
    PR("pr"),
    FULL("full"),
    ;

    companion object {
        fun parse(raw: String?): BenchmarkSuiteTier = when (raw?.trim()?.lowercase()) {
            "pr" -> PR
            else -> FULL
        }
    }
}

internal object BenchmarkConfig {
    const val TARGET_PACKAGE = "app.linkpoint.viewer"
    const val TARGET_ACTIVITY = "app.linkpoint.viewer.MainActivity"

    const val TAG_LOGIN_SCROLL_CONTAINER = "login_scroll_container"
    const val TAG_LOGIN_GRID_SELECTOR = "login_grid_selector"
    const val TAG_LOGIN_PRESET_GRID_AGNI = "login_preset_grid_agni"
    const val TAG_LOGIN_PRESET_GRID_LOCAL = "login_preset_grid_local"
    const val TAG_LOGIN_ADD_CUSTOM_GRID = "login_add_custom_grid"
    const val TAG_LOGIN_NAME_INPUT = "login_name_input"
    const val TAG_LOGIN_PASSWORD_INPUT = "login_password_input"
    const val TAG_LOGIN_SUBMIT_BUTTON = "login_submit_button"
    const val TAG_LOGIN_SUBMIT_BLOCKER_REASON = "login_submit_blocker_reason"
    const val TAG_NAV_TAB_WORLD = "nav_tab_world"
    const val TAG_WORLD_SURFACE_VIEW = "world_surface_view"
    const val TAG_UPDATE_AVAILABLE_DIALOG = "update_available_dialog"
    const val TAG_UPDATE_LATER_BUTTON = "update_later_button"
    const val TAG_CRASH_DETECTED_DIALOG = "crash_detected_dialog"
    const val TAG_CRASH_DIALOG_DISMISS = "crash_dialog_dismiss"

    const val AGNI_GRID_LABEL = "Second Life"
    const val LOCAL_GRID_LABEL = "On-device Local Region"
    const val ADD_CUSTOM_GRID_LABEL = "Add custom grid"

    const val EXTRA_BENCHMARK_MODE = "benchmark_mode"
    const val EXTRA_BENCHMARK_BACKEND = "benchmark_backend"
    const val EXTRA_BENCHMARK_FILAMENT_API = "benchmark_filament_api"
    const val EXTRA_BENCHMARK_WORKLOAD = "benchmark_workload"
    const val EXTRA_BENCHMARK_TAB = "benchmark_tab"
    const val EXTRA_BENCHMARK_LOGIN_URL = "benchmark_login_url"
    const val EXTRA_BENCHMARK_AVATAR_NAME = "benchmark_avatar_name"
    const val EXTRA_BENCHMARK_AVATAR_PASSWORD = "benchmark_avatar_password"
    const val EXTRA_BENCHMARK_TELEPORT_REGION = "benchmark_teleport_region"
    const val EXTRA_BENCHMARK_TELEPORT_REGION_ENCODED = "benchmark_teleport_region_encoded"

    private const val ARG_ITERATIONS = "linkpoint.benchmark.iterations"
    private const val ARG_AVATAR_NAME = "linkpoint.benchmark.avatarName"
    private const val ARG_AVATAR_PASSWORD = "linkpoint.benchmark.avatarPassword"
    private const val ARG_BACKEND = "linkpoint.benchmark.backend"
    private const val ARG_FILAMENT_API = "linkpoint.benchmark.filamentApi"
    private const val ARG_WORKLOAD = "linkpoint.benchmark.workload"
    private const val ARG_SUITE_TIER = "linkpoint.benchmark.suiteTier"
    private const val ARG_REQUIRE_HARDWARE_VULKAN = "linkpoint.requireHardwareVulkan"

    private const val VULKAN_1_1_VERSION: Int = (1 shl 22) or (1 shl 12)
    private const val VULKAN_1_2_VERSION: Int = (1 shl 22) or (2 shl 12)

    private val EMULATOR_HARDWARE_TOKENS = listOf(
        "goldfish",
        "ranchu",
        "cutf_cvm",
        "vbox86",
    )
    private val EMULATOR_PRODUCT_TOKENS = listOf(
        "sdk_gphone",
        "sdk_slim",
        "sdk_x86",
        "sdk_google",
        "google_sdk",
        "emulator64",
        "emulator",
        "vbox86p",
        "simulator",
    )
    private val EMULATOR_MODEL_TOKENS = listOf(
        "google_sdk",
        "emulator64",
        "emulator",
        "android sdk built for",
        "sdk_gphone",
        "sdk_slim",
    )
    private val EMULATOR_FINGERPRINT_TOKENS = listOf(
        "sdk_gphone",
        "sdk_slim",
        "emulator64",
        "emulator",
    )

    const val DEFAULT_STARTUP_ITERATIONS = 5
    const val DEFAULT_FRAME_ITERATIONS = 5
    const val UI_WAIT_TIMEOUT_MS = 15_000L
    const val WORLD_READY_TIMEOUT_MS = 60_000L

    fun resolveIterations(defaultValue: Int): Int = InstrumentationRegistry.getArguments()
        .getString(ARG_ITERATIONS)
        ?.trim()
        ?.toIntOrNull()
        ?.coerceAtLeast(1)
        ?: defaultValue

    fun resolveAvatarName(): String = InstrumentationRegistry.getArguments()
        .getString(ARG_AVATAR_NAME)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "Benchmark Resident"

    fun resolveAvatarPassword(): String = InstrumentationRegistry.getArguments()
        .getString(ARG_AVATAR_PASSWORD)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "benchmark-pass"

    fun resolveBackendFilter(): BenchmarkBackend? = BenchmarkBackend.parseOrNull(
        InstrumentationRegistry.getArguments().getString(ARG_BACKEND),
    )

    fun resolveFilamentApiFilter(): BenchmarkFilamentApi? = BenchmarkFilamentApi.parseOrNull(
        InstrumentationRegistry.getArguments().getString(ARG_FILAMENT_API),
    )

    fun resolveWorkloadFilter(): BenchmarkWorkload? = BenchmarkWorkload.parseOrNull(
        InstrumentationRegistry.getArguments().getString(ARG_WORKLOAD),
    )

    fun resolveSuiteTier(): BenchmarkSuiteTier = BenchmarkSuiteTier.parse(
        InstrumentationRegistry.getArguments().getString(ARG_SUITE_TIER),
    )

    fun resolveRequireHardwareVulkan(): Boolean = InstrumentationRegistry.getArguments()
        .getString(ARG_REQUIRE_HARDWARE_VULKAN)
        ?.trim()
        .equals("true", ignoreCase = true)

    /**
     * Returns true when running on an Android emulator / SwiftShader build rather than
     * physical device hardware, mirroring `ThermalStabilityInstrumentationTest`.
     */
    fun isSoftwareEmulatorBuild(
        fingerprint: String = Build.FINGERPRINT.orEmpty(),
        model: String = Build.MODEL.orEmpty(),
        hardware: String = Build.HARDWARE.orEmpty(),
        product: String = Build.PRODUCT.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
        device: String = Build.DEVICE.orEmpty(),
    ): Boolean {
        val fp = fingerprint.lowercase()
        val mdl = model.lowercase()
        val hw = hardware.lowercase()
        val prod = product.lowercase()
        val br = brand.lowercase()
        val dev = device.lowercase()
        return fp.startsWith("generic") ||
            fp.startsWith("unknown") ||
            EMULATOR_FINGERPRINT_TOKENS.any { fp.contains(it) } ||
            EMULATOR_HARDWARE_TOKENS.any { hw.contains(it) } ||
            EMULATOR_PRODUCT_TOKENS.any { prod.contains(it) } ||
            EMULATOR_MODEL_TOKENS.any { mdl.contains(it) } ||
            (br.startsWith("generic") && dev.startsWith("generic"))
    }

    /**
     * Probes whether the device supports non-emulated hardware Vulkan 1.1+ using Android
     * [PackageManager] feature flags and [Build] properties without depending on `:world`.
     */
    fun probeHardwareVulkan11Support(context: Context): VulkanHardwareProbeResult {
        val isSoftwareEmulator = isSoftwareEmulatorBuild()
        val deviceModel = Build.MODEL.orEmpty()
        val board = Build.BOARD.orEmpty()
        val hardware = Build.HARDWARE.orEmpty()
        val denylistHaystack = listOf(deviceModel, board, hardware)
            .joinToString(" ")
            .lowercase()
        val isDenylisted = denylistHaystack.isNotBlank() &&
            DeviceTierThresholds.VULKAN_DRIVER_DENYLIST_TOKENS.any { token ->
                denylistHaystack.contains(token)
            }
        val (isVulkan11OrHigher, hardwareLevel) = runCatching {
            val pm = context.packageManager
            val features = pm.systemAvailableFeatures.orEmpty()
            val versionFeature = features.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            val levelFeature = features.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }
            val hasVersionFeature = versionFeature != null ||
                pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
            val versionRaw = when {
                versionFeature != null && versionFeature.version > 0 -> versionFeature.version
                pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, VULKAN_1_2_VERSION) -> VULKAN_1_2_VERSION
                pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, VULKAN_1_1_VERSION) -> VULKAN_1_1_VERSION
                hasVersionFeature -> 1 shl 22
                else -> 0
            }
            val major = if (versionRaw > 0) (versionRaw ushr 22) and 0x3FF else 0
            val minor = if (versionRaw > 0) (versionRaw ushr 12) and 0x3FF else 0
            val vulkan11 = hasVersionFeature && (major > 1 || (major == 1 && minor >= 1))
            val hwLevel = when {
                levelFeature != null -> levelFeature.version
                pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL, 1) -> 1
                pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL, 0) -> 0
                else -> -1
            }
            vulkan11 to hwLevel
        }.getOrDefault(false to -1)
        return VulkanHardwareProbeResult(
            isSoftwareEmulator = isSoftwareEmulator,
            isVulkan11OrHigher = isVulkan11OrHigher,
            hardwareLevel = hardwareLevel,
            isDenylisted = isDenylisted,
            deviceModel = deviceModel,
            board = board,
        )
    }

    /**
     * Determines whether a benchmark case should execute given the active
     * `linkpoint.benchmark.suiteTier`, `linkpoint.benchmark.backend`,
     * `linkpoint.benchmark.filamentApi`, and `linkpoint.benchmark.workload`
     * instrumentation arguments.
     */
    fun shouldRunCase(
        backend: BenchmarkBackend? = null,
        workload: BenchmarkWorkload? = null,
        tier: BenchmarkSuiteTier = BenchmarkSuiteTier.PR,
        filamentApi: BenchmarkFilamentApi? = null,
    ): Boolean {
        val activeTier = resolveSuiteTier()
        val backendFilter = resolveBackendFilter()
        val filamentApiFilter = resolveFilamentApiFilter()
        val workloadFilter = resolveWorkloadFilter()
        if (backendFilter != null && backend != null) {
            val matchesBackend = when (backendFilter) {
                BenchmarkBackend.FILAMENT_VULKAN ->
                    backend == BenchmarkBackend.FILAMENT_VULKAN ||
                        (backend == BenchmarkBackend.FILAMENT && filamentApi == BenchmarkFilamentApi.VULKAN)

                else -> backend == backendFilter
            }
            if (!matchesBackend) {
                return false
            }
        }
        val effectiveFilamentApi = when {
            filamentApi != null -> filamentApi
            backend == BenchmarkBackend.FILAMENT_VULKAN -> BenchmarkFilamentApi.VULKAN
            else -> null
        }
        if (filamentApiFilter != null && effectiveFilamentApi != filamentApiFilter) {
            return false
        }
        if (workloadFilter != null && workload != null && workload != workloadFilter) {
            return false
        }
        // Explicit backend/filamentApi/workload filters override the PR tier cap so engineers can
        // run any specific case directly on hardware or emulator.
        if (backendFilter == null &&
            filamentApiFilter == null &&
            workloadFilter == null &&
            activeTier == BenchmarkSuiteTier.PR &&
            tier == BenchmarkSuiteTier.FULL
        ) {
            return false
        }
        return true
    }

    /**
     * Marks a launch intent as benchmark mode so `MainActivity.handleBenchmarkIntent`
     * suppresses automatic startup update checks/dialogs in the `benchmark` build type.
     */
    fun applyBenchmarkModeExtras(intent: Intent) {
        val _ = intent.putExtra(EXTRA_BENCHMARK_MODE, true)
    }

    /**
     * Attaches benchmark-only extras consumed by `MainActivity.handleBenchmarkIntent`
     * in the `benchmark` build type (ignored in `release` builds).
     */
    fun applyBenchmarkExtras(
        intent: Intent,
        backend: BenchmarkBackend,
        workload: BenchmarkWorkload,
        loginUrl: String? = null,
        filamentApi: BenchmarkFilamentApi = BenchmarkFilamentApi.AUTO,
    ) {
        applyBenchmarkModeExtras(intent)
        val _ = intent.putExtra(EXTRA_BENCHMARK_BACKEND, backend.argValue)
        val resolvedFilamentApiKey = when (backend) {
            BenchmarkBackend.FILAMENT_VULKAN -> BenchmarkFilamentApi.VULKAN.argValue
            BenchmarkBackend.FILAMENT -> filamentApi.argValue
            BenchmarkBackend.OPENGL_ES -> null
        }
        resolvedFilamentApiKey?.let { apiKey ->
            val _ = intent.putExtra(EXTRA_BENCHMARK_FILAMENT_API, apiKey)
        }
        val _ = intent.putExtra(EXTRA_BENCHMARK_WORKLOAD, workload.argValue)
        val _ = intent.putExtra(EXTRA_BENCHMARK_TAB, "WORLD")
        if (!loginUrl.isNullOrBlank()) {
            val _ = intent.putExtra(EXTRA_BENCHMARK_LOGIN_URL, loginUrl)
            val _ = intent.putExtra(EXTRA_BENCHMARK_AVATAR_NAME, resolveAvatarName())
            val _ = intent.putExtra(EXTRA_BENCHMARK_AVATAR_PASSWORD, resolveAvatarPassword())
        }
    }

    /**
     * Force-stops the target app process so connected viewport benchmark sessions
     * cannot leak into subsequent tests (such as `loginScreenFrameTiming` or
     * `StartupBenchmark.startupWarm`) when running under `StartupMode.WARM`.
     */
    fun forceStopTargetApp() {
        val _ = runCatching {
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            device.executeShellCommand("am force-stop $TARGET_PACKAGE")
        }
    }

    /**
     * Dismisses the runtime notification permission prompt if Android displays it
     * on first launch (API 33+).
     */
    fun dismissPermissionDialogIfPresent(device: UiDevice) {
        val allowButton =
            device.findObject(By.res("com.android.permissioncontroller:id/permission_allow_button"))
                ?: device.findObject(By.text("Allow"))
        if (allowButton != null) {
            allowButton.click()
            device.waitForIdle()
        }
    }

    fun grantNotificationPermission(device: UiDevice) {
        val _ = runCatching {
            device.executeShellCommand(
                "pm grant $TARGET_PACKAGE android.permission.POST_NOTIFICATIONS",
            )
        }
    }

    /**
     * Defensively dismisses the in-app "Update available" modal dialog if it appears
     * over the login or world screen (e.g. when the benchmark APK version trails GitHub releases).
     */
    fun dismissUpdateDialogIfPresent(device: UiDevice) {
        val updateDialogVisible =
            device.hasObject(By.res(TAG_UPDATE_AVAILABLE_DIALOG)) ||
                device.hasObject(By.text("Update available"))
        if (!updateDialogVisible) return
        val laterButton =
            device.findObject(By.res(TAG_UPDATE_LATER_BUTTON))
                ?: device.findObject(By.text("Later"))
        if (laterButton != null) {
            laterButton.click()
            val _ = device.wait(Until.gone(By.text("Update available")), 2_000L)
            device.waitForIdle()
        }
    }

    /**
     * Defensively dismisses the in-app "Previous Crash Detected" modal dialog if an earlier
     * crash or ANR on the shared emulator left an unacknowledged crash prompt on screen.
     */
    fun dismissCrashDialogIfPresent(device: UiDevice) {
        val crashDialogVisible =
            device.hasObject(By.res(TAG_CRASH_DETECTED_DIALOG)) ||
                device.hasObject(By.text("Previous Crash Detected"))
        if (!crashDialogVisible) return
        val dismissButton =
            device.findObject(By.res(TAG_CRASH_DIALOG_DISMISS))
                ?: device.findObject(By.text("Not now"))
        if (dismissButton != null) {
            dismissButton.click()
            val _ = device.wait(Until.gone(By.text("Previous Crash Detected")), 2_000L)
            device.waitForIdle()
        }
    }

    /**
     * Waits until the Linkpoint login screen is rendered and ready for interaction.
     */
    fun waitForLoginScreen(device: UiDevice, timeoutMs: Long = UI_WAIT_TIMEOUT_MS): Boolean {
        // MainActivity auto-requests POST_NOTIFICATIONS on first launch
        // (Publish #671/#672 FrameTimingBenchmark never saw the login
        // screen). The app instrumentation suite grants it by rule; the
        // benchmark must do the same, and keep dismissing inside the same
        // wait budget in case the prompt lands after the first check.
        grantNotificationPermission(device)
        val deadlineMs = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadlineMs) {
            dismissPermissionDialogIfPresent(device)
            dismissUpdateDialogIfPresent(device)
            dismissCrashDialogIfPresent(device)
            if (device.hasObject(By.res(TAG_LOGIN_GRID_SELECTOR)) ||
                device.hasObject(By.res(TAG_LOGIN_NAME_INPUT))
            ) {
                return true
            }
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (remainingMs <= 0L) break
            val _ = device.wait(
                Until.hasObject(By.res(TAG_LOGIN_GRID_SELECTOR)),
                minOf(1_000L, remainingMs),
            )
        }
        dismissPermissionDialogIfPresent(device)
        dismissUpdateDialogIfPresent(device)
        dismissCrashDialogIfPresent(device)
        val found = device.hasObject(By.res(TAG_LOGIN_GRID_SELECTOR)) ||
            device.wait(Until.hasObject(By.res(TAG_LOGIN_NAME_INPUT)), 2_000L)
        if (!found) {
            logSafeUiState(device, "login screen not found")
        }
        return found
    }

    /**
     * Report only known resource presence and fixed UI categories. Never dump
     * a hierarchy or include arbitrary node text in test logs or JUnit XML.
     */
    fun captureDiagnosticSummary(device: UiDevice, extraContext: String? = null): String {
        val present = BENCHMARK_SAFE_UI_RESOURCE_IDS.filter { resourceId ->
            runCatching { device.hasObject(By.res(resourceId)) }.getOrDefault(false)
        }
        return safeBenchmarkUiDiagnosticSummary(device.currentPackageName, present, extraContext)
    }

    private fun logSafeUiState(device: UiDevice, reason: String) {
        Log.e("BenchmarkConfig", "$reason; ${captureDiagnosticSummary(device)}")
    }

    /**
     * Finds the login screen's vertical scroll container and applies a proportional
     * gesture margin so flings/scrolls never invert bounds on compact viewports.
     */
    fun findLoginScrollContainer(device: UiDevice): UiObject2? {
        val container = device.findObject(By.res(TAG_LOGIN_SCROLL_CONTAINER))
            ?: device.findObject(By.scrollable(true))
        container?.setGestureMarginPercentage(0.15f)
        return container
    }

    /**
     * Returns true if the Android soft keyboard (IME) is currently shown on screen.
     */
    fun isImeVisible(device: UiDevice): Boolean = runCatching {
        device.executeShellCommand("dumpsys input_method")
            .contains("mInputShown=true")
    }.getOrDefault(false)

    /**
     * Returns true when `app.linkpoint.viewer` is currently in the foreground and showing
     * the login screen (`login_grid_selector` or `login_name_input`).
     */
    fun isLoginScreenReadyInForeground(device: UiDevice): Boolean = device.currentPackageName == TARGET_PACKAGE &&
        (
            device.hasObject(By.res(TAG_LOGIN_GRID_SELECTOR)) ||
                device.hasObject(By.res(TAG_LOGIN_NAME_INPUT))
            )

    /**
     * Returns true when `app.linkpoint.viewer` is currently in the foreground and showing
     * the 3D viewport (`world_surface_view`).
     */
    fun isViewportReadyInForeground(device: UiDevice): Boolean = device.currentPackageName == TARGET_PACKAGE &&
        device.hasObject(By.res(TAG_WORLD_SURFACE_VIEW))

    /**
     * Returns true when a dismissible login grid selector dropdown popup is open.
     * Login grid presets (`login_preset_grid_agni`, `login_preset_grid_local`) and
     * `login_add_custom_grid` render permanently inline inside `ThemedFlowActionRow`,
     * so they never indicate an open dropdown popup.
     */
    fun isLoginGridMenuOpen(device: UiDevice): Boolean = false

    /**
     * Waits up to [timeoutMs] for a dismissible login grid selector dropdown popup to appear.
     * Always returns false for the inline preset chip layout.
     */
    fun waitForLoginGridMenuOpen(device: UiDevice, timeoutMs: Long = 2_000L): Boolean = isLoginGridMenuOpen(device)

    /**
     * No-op guard for the inline login grid chip layout where preset and custom grid chips
     * remain permanently visible rather than rendering inside a dismissible dropdown.
     * Never sends `device.pressBack()` on the root login screen so `MainActivity` cannot
     * be exited to the launcher.
     */
    fun closeLoginGridMenuIfOpen(device: UiDevice) {
        if (!isLoginGridMenuOpen(device)) return
    }

    /**
     * Scrolls the login form back to the top so `login_grid_selector` and the inline
     * preset grid chips are visibly clickable before a subsequent `startupMode = null`
     * iteration starts.
     */
    fun ensureLoginTopVisible(device: UiDevice) {
        var gridSelector = device.findObject(By.res(TAG_LOGIN_GRID_SELECTOR))
        var presetChip =
            device.findObject(By.res(TAG_LOGIN_PRESET_GRID_AGNI))
                ?: device.findObject(By.res(TAG_LOGIN_PRESET_GRID_LOCAL))
        repeat(4) {
            val selectorVisible = gridSelector != null && isObjectVisiblyClickable(device, gridSelector)
            val chipVisible = presetChip != null && isObjectVisiblyClickable(device, presetChip)
            if (selectorVisible && chipVisible) {
                return
            }
            val scrollContainer = findLoginScrollContainer(device) ?: return
            val _ = scrollContainer.scroll(Direction.UP, 0.8f)
            device.waitForIdle()
            gridSelector = device.findObject(By.res(TAG_LOGIN_GRID_SELECTOR))
            presetChip =
                device.findObject(By.res(TAG_LOGIN_PRESET_GRID_AGNI))
                    ?: device.findObject(By.res(TAG_LOGIN_PRESET_GRID_LOCAL))
        }
    }

    /**
     * Dismisses the soft keyboard only when `app.linkpoint.viewer` is in the foreground
     * and `mInputShown=true`, avoiding an unguarded Back press that could exit `MainActivity`.
     */
    fun dismissImeIfOpen(device: UiDevice) {
        if (device.currentPackageName == TARGET_PACKAGE && isImeVisible(device)) {
            val _ = device.pressBack()
            device.waitForIdle()
        }
    }

    private fun isObjectVisiblyClickable(device: UiDevice, obj: UiObject2): Boolean {
        val bounds = obj.visibleBounds
        val containerBottom = findLoginScrollContainer(device)?.visibleBounds?.bottom
            ?: device.displayHeight
        return bounds.width() >= 48 &&
            bounds.height() >= 32 &&
            bounds.top >= 0 &&
            bounds.bottom <= containerBottom
    }

    private fun findVisibleLoginInput(device: UiDevice, resourceTag: String): UiObject2? {
        fun visibleInput(): UiObject2? = device.findObject(By.res(resourceTag))
            ?.takeIf { isObjectVisiblyClickable(device, it) }

        visibleInput()?.let { return it }
        // The grid selector and credential form share a scroll container. The input
        // can be outside the accessibility viewport after a preset or IME relayout.
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            var remaining = 5
            while (remaining-- > 0) {
                val scrollContainer = findLoginScrollContainer(device) ?: return null
                val canContinue = scrollContainer.scroll(direction, 0.6f)
                device.waitForIdle()
                visibleInput()?.let { return it }
                if (!canContinue) break
            }
        }
        return visibleInput()
    }

    /**
     * Replace a visible login field using its Compose accessibility SetText action.
     * UiObject2.setText logs the supplied value and does not report action success.
     * Never expose a password to that API, or require a plaintext echo.
     */
    fun setTextSafely(device: UiDevice, resourceTag: String, value: String) {
        val secureField = resourceTag == TAG_LOGIN_PASSWORD_INPUT
        repeat(3) {
            try {
                dismissImeIfOpen(device)
                val target = findVisibleLoginInput(device, resourceTag)
                if (target != null) {
                    // Keep the name interaction in the measured login UI. A password
                    // can accept SetText directly without opening an obscuring IME.
                    if (!secureField) {
                        target.click()
                        device.waitForIdle()
                    }
                    val refreshed = device.findObject(By.res(resourceTag))
                    if (refreshed != null) {
                        val node = refreshed.accessibilityNodeInfo
                        if (node.isEditable && node.isEnabled && node.isPassword == secureField) {
                            val args = Bundle().apply {
                                putString(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                            }
                            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                                device.waitForIdle()
                                val updated = device.findObject(By.res(resourceTag))?.accessibilityNodeInfo
                                if (updated != null && updated.isPassword == secureField &&
                                    benchmarkLoginInputEchoMatches(value, updated.text, secureField)
                                ) {
                                    return
                                }
                            }
                        }
                    }
                }
            } catch (_: StaleObjectException) {
                // Retry without attaching an exception that may contain accessibility data.
            }
            device.waitForIdle()
        }
        // captureDiagnosticSummary reports only fixed foreground/category/resource-ID presence.
        throw AssertionError(
            "Could not set and verify benchmark input $resourceTag after 3 attempts " +
                "(${captureDiagnosticSummary(device)})",
        )
    }

    /**
     * Waits for the 3D viewport (`world_surface_view`) to appear while dismissing
     * any runtime permission dialog that may appear on first launch.
     */
    fun waitForViewport(device: UiDevice, timeoutMs: Long = WORLD_READY_TIMEOUT_MS): Boolean {
        grantNotificationPermission(device)
        val deadlineMs = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadlineMs) {
            dismissPermissionDialogIfPresent(device)
            dismissUpdateDialogIfPresent(device)
            dismissCrashDialogIfPresent(device)
            if (device.hasObject(By.res(TAG_WORLD_SURFACE_VIEW))) {
                return true
            }
            // Main() opens on NavDestination.CHAT by default; if the shell is mounted
            // on another tab, switch to the 3D World tab so WorldScreen mounts.
            val worldTab = device.findObject(By.res(TAG_NAV_TAB_WORLD))
            if (worldTab != null && !worldTab.isSelected) {
                worldTab.click()
                device.waitForIdle()
                if (device.hasObject(By.res(TAG_WORLD_SURFACE_VIEW))) {
                    return true
                }
            }
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (remainingMs <= 0L) break
            val _ = device.wait(
                Until.hasObject(By.res(TAG_WORLD_SURFACE_VIEW)),
                minOf(1_000L, remainingMs),
            )
        }
        val found = device.hasObject(By.res(TAG_WORLD_SURFACE_VIEW))
        if (!found) {
            logSafeUiState(device, "world_surface_view not found")
        }
        return found
    }

    private fun ensureLocalGridSelected(device: UiDevice) {
        dismissUpdateDialogIfPresent(device)
        dismissCrashDialogIfPresent(device)
        ensureLoginTopVisible(device)
        val selector = device.findObject(By.res(TAG_LOGIN_GRID_SELECTOR))
        val alreadyLocal =
            selector?.text?.contains(LOCAL_GRID_LABEL, ignoreCase = true) == true ||
                selector?.hasObject(By.textContains(LOCAL_GRID_LABEL)) == true
        if (alreadyLocal) return

        var localChip =
            device.findObject(By.res(TAG_LOGIN_PRESET_GRID_LOCAL))
                ?: device.findObjects(By.textContains(LOCAL_GRID_LABEL)).lastOrNull()
                ?: device.wait(Until.findObject(By.res(TAG_LOGIN_PRESET_GRID_LOCAL)), 2_000L)
        repeat(3) {
            if (localChip != null && isObjectVisiblyClickable(device, localChip)) {
                return@repeat
            }
            val scrollContainer = findLoginScrollContainer(device) ?: return@repeat
            val _ = scrollContainer.scroll(Direction.UP, 0.8f)
            device.waitForIdle()
            localChip =
                device.findObject(By.res(TAG_LOGIN_PRESET_GRID_LOCAL))
                    ?: device.findObjects(By.textContains(LOCAL_GRID_LABEL)).lastOrNull()
        }
        if (localChip != null) {
            localChip.click()
            device.waitForIdle()
        }
    }

    private fun scrollToSubmitButton(device: UiDevice): UiObject2? {
        var submitButton = device.findObject(By.res(TAG_LOGIN_SUBMIT_BUTTON))
        repeat(5) {
            if (submitButton != null && isObjectVisiblyClickable(device, submitButton)) {
                return submitButton
            }
            val scrollContainer = findLoginScrollContainer(device) ?: return@repeat
            val _ = scrollContainer.scroll(Direction.DOWN, 0.8f)
            device.waitForIdle()
            submitButton = device.findObject(By.res(TAG_LOGIN_SUBMIT_BUTTON))
        }
        return submitButton ?: device.wait(Until.findObject(By.res(TAG_LOGIN_SUBMIT_BUTTON)), 5_000L)
    }

    /**
     * Selects the Local / MockGrid preset, populates credentials, submits login,
     * and waits for the 3D viewport (`world_surface_view`) to appear.
     */
    fun loginToMockGridAndWaitForViewport(device: UiDevice): Boolean {
        if (device.hasObject(By.res(TAG_WORLD_SURFACE_VIEW))) {
            return true
        }
        if (!waitForLoginScreen(device)) {
            return false
        }

        ensureLocalGridSelected(device)
        setTextSafely(device, TAG_LOGIN_NAME_INPUT, resolveAvatarName())
        dismissImeIfOpen(device)
        setTextSafely(device, TAG_LOGIN_PASSWORD_INPUT, resolveAvatarPassword())
        dismissImeIfOpen(device)
        dismissUpdateDialogIfPresent(device)
        dismissCrashDialogIfPresent(device)

        var submitButton = scrollToSubmitButton(device)
        val hasBlocker = device.hasObject(By.res(TAG_LOGIN_SUBMIT_BLOCKER_REASON))
        if (hasBlocker || submitButton?.isEnabled == false) {
            Log.w("BenchmarkConfig", "Login submit blocked (hasBlocker=$hasBlocker); re-selecting local grid")
            ensureLocalGridSelected(device)
            submitButton = scrollToSubmitButton(device)
        }
        if (submitButton != null) {
            if (!submitButton.isEnabled || device.hasObject(By.res(TAG_LOGIN_SUBMIT_BLOCKER_REASON))) {
                Log.w("BenchmarkConfig", "login_submit_button is still disabled/blocked before click")
            }
            submitButton.click()
            device.waitForIdle()
        } else {
            Log.w("BenchmarkConfig", "login_submit_button not found after scrolling")
        }

        return waitForViewport(device)
    }

    private fun teleportUiState(device: UiDevice): String = when {
        device.hasObject(By.res("teleport_banner_retry_button")) -> "failed-banner"
        device.hasObject(By.res("teleport_recovery_retry")) -> "failed-recovery"
        device.hasObject(By.res("teleport_status_banner")) -> "status-banner"
        device.hasObject(By.res(TAG_WORLD_SURFACE_VIEW)) -> "viewport-only"
        else -> "unavailable"
    }

    internal fun buildBenchmarkTeleportCommand(regionName: String): String {
        // Uri.encode retains shell metacharacters such as apostrophes, parentheses and '*'.
        // Form encoding plus these two replacements leaves only shell-safe URI component bytes.
        val encodedRegion = URLEncoder.encode(regionName, Charsets.UTF_8.name())
            .replace("+", "%20")
            .replace("*", "%2A")
        return "am start -n $TARGET_PACKAGE/$TARGET_ACTIVITY " +
            "-f 0x20000000 " +
            "--es $EXTRA_BENCHMARK_TELEPORT_REGION_ENCODED $encodedRegion"
    }

    /**
     * Delivers a single-top benchmark teleport intent to `MainActivity` so
     * `teleport-churn` workloads exercise cross-region asset/cache turnover,
     * failing immediately if `am start` reports an error or if [waitForTransition]
     * does not observe the region switch and initial asset streaming in time.
     */
    fun triggerBenchmarkTeleport(
        device: UiDevice,
        regionName: String,
        transitionFailureDetails: (() -> String)? = null,
        waitForTransition: (() -> Boolean)? = null,
    ) {
        val output = try {
            device.executeShellCommand(buildBenchmarkTeleportCommand(regionName)).trim()
        } catch (t: Throwable) {
            throw AssertionError(
                "Failed to dispatch benchmark teleport intent to region '$regionName' " +
                    "(${captureDiagnosticSummary(device, extraContext = "teleport=$regionName")})",
                t,
            )
        }
        if (output.contains("Error:", ignoreCase = true) ||
            output.contains("Exception", ignoreCase = true)
        ) {
            throw AssertionError(
                "Benchmark teleport intent for region '$regionName' failed via am start: $output " +
                    "(${captureDiagnosticSummary(device, extraContext = "teleport=$regionName")})",
            )
        }
        device.waitForIdle()
        if (waitForTransition != null && !waitForTransition()) {
            val details = transitionFailureDetails?.invoke().orEmpty()
            val context = if (details.isEmpty()) "teleport=$regionName" else "teleport=$regionName; $details"
            throw AssertionError(
                "Timed out waiting for benchmark teleport transition and initial asset streaming " +
                    "for region '$regionName' (${captureDiagnosticSummary(device, extraContext = "teleport=")}; " +
                    "$context; uiTeleportState=${teleportUiState(device)})",
            )
        }
    }

    /**
     * Asserts that `app.linkpoint.viewer` is currently in the foreground so
     * `measureBlock` interactions can never silently execute against the Home launcher.
     */
    fun assertTargetAppInForeground(device: UiDevice, context: String) {
        val currentPkg = device.currentPackageName
        if (currentPkg != TARGET_PACKAGE) {
            val diagnostics = captureDiagnosticSummary(device, extraContext = context)
            throw AssertionError(
                "Expected $TARGET_PACKAGE in foreground during $context, " +
                    "but target was not foreground ($diagnostics)",
            )
        }
    }

    /**
     * Performs deterministic camera-pan gestures across the center of the 3D viewport
     * so `FrameTimingMetric` records frame durations under active camera motion.
     */
    fun performViewportCameraPan(device: UiDevice) {
        assertTargetAppInForeground(device, "performViewportCameraPan")
        val viewport =
            device.findObject(By.res(TAG_WORLD_SURFACE_VIEW))
                ?: device.wait(Until.findObject(By.res(TAG_WORLD_SURFACE_VIEW)), 3_000L)
        if (viewport == null) {
            val diagnostics = captureDiagnosticSummary(device, extraContext = "performViewportCameraPan")
            throw AssertionError(
                "Expected $TAG_WORLD_SURFACE_VIEW to be visible during camera pan ($diagnostics)",
            )
        }
        val bounds = viewport.visibleBounds
        val centerX = bounds.centerX()
        val centerY = bounds.centerY()
        val spanX = (bounds.width() * 0.30f).toInt().coerceAtLeast(80)
        val spanY = (bounds.height() * 0.20f).toInt().coerceAtLeast(60)

        val gestures = listOf(
            Point(centerX - spanX, centerY) to Point(centerX + spanX, centerY),
            Point(centerX + spanX, centerY) to Point(centerX - spanX, centerY),
            Point(centerX, centerY - spanY) to Point(centerX, centerY + spanY),
            Point(centerX, centerY + spanY) to Point(centerX, centerY - spanY),
        )
        for ((start, end) in gestures) {
            val _ = device.drag(start.x, start.y, end.x, end.y, 24)
            device.waitForIdle()
        }
    }
}

/** Compose's password semantics expose the transformed bullet mask, never a plaintext echo. */
internal fun benchmarkLoginInputEchoMatches(expected: String, observed: CharSequence?, secureField: Boolean): Boolean = if (secureField) {
    observed != null && observed.length == expected.length && observed.all { it == '\u2022' }
} else {
    observed?.toString() == expected
}

private val BENCHMARK_SAFE_UI_RESOURCE_IDS = listOf(
    "login_scroll_container",
    "login_grid_selector",
    "login_preset_grid_agni",
    "login_preset_grid_local",
    "login_add_custom_grid",
    "login_name_input",
    "login_password_input",
    "login_submit_button",
    "login_submit_blocker_reason",
    "nav_tab_world",
    "world_surface_view",
    "update_available_dialog",
    "update_later_button",
    "crash_detected_dialog",
    "crash_dialog_dismiss",
    "teleport_status_banner",
    "teleport_banner_retry_button",
    "teleport_recovery_retry",
)

internal fun safeBenchmarkUiDiagnosticSummary(currentPackage: String?, presentResourceIds: Collection<String>, extraContext: String? = null): String {
    val foreground = when (currentPackage) {
        "app.linkpoint.viewer" -> "viewer"
        null -> "unknown"
        else -> "other"
    }
    val category = when {
        extraContext.isNullOrBlank() -> "none"
        extraContext.startsWith("teleport=") -> "teleport"
        extraContext.startsWith("backend=") -> "viewport"
        extraContext == "performViewportCameraPan" -> "camera-pan"
        else -> "benchmark"
    }
    val safeIds = BENCHMARK_SAFE_UI_RESOURCE_IDS.filter { it in presentResourceIds }
    return "foreground=$foreground; category=$category; resIds=${safeIds.joinToString(prefix = "[", postfix = "]")}"
}

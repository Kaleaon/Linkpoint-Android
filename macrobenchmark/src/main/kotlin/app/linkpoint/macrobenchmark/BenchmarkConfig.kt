package app.linkpoint.macrobenchmark

import android.graphics.Point
import android.util.Log
import java.io.ByteArrayOutputStream
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until

internal object BenchmarkConfig {
    const val TARGET_PACKAGE = "app.linkpoint.viewer"

    const val TAG_LOGIN_GRID_SELECTOR = "login_grid_selector"
    const val TAG_LOGIN_NAME_INPUT = "login_name_input"
    const val TAG_LOGIN_PASSWORD_INPUT = "login_password_input"
    const val TAG_LOGIN_SUBMIT_BUTTON = "login_submit_button"
    const val TAG_WORLD_SURFACE_VIEW = "world_surface_view"

    const val LOCAL_GRID_LABEL = "On-device Local Region"

    private const val ARG_ITERATIONS = "linkpoint.benchmark.iterations"
    private const val ARG_AVATAR_NAME = "linkpoint.benchmark.avatarName"
    private const val ARG_AVATAR_PASSWORD = "linkpoint.benchmark.avatarPassword"

    const val DEFAULT_STARTUP_ITERATIONS = 5
    const val DEFAULT_FRAME_ITERATIONS = 3
    const val UI_WAIT_TIMEOUT_MS = 15_000L
    const val WORLD_READY_TIMEOUT_MS = 30_000L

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

    /**
     * Waits until the Linkpoint login screen is rendered and ready for interaction.
     */
    fun waitForLoginScreen(device: UiDevice, timeoutMs: Long = UI_WAIT_TIMEOUT_MS): Boolean {
        // MainActivity auto-requests POST_NOTIFICATIONS on first launch
        // (Publish #671/#672 FrameTimingBenchmark never saw the login
        // screen). The app instrumentation suite grants it by rule; the
        // benchmark must do the same, and keep dismissing inside the same
        // wait budget in case the prompt lands after the first check.
        val _ = runCatching {
            device.executeShellCommand(
                "pm grant $TARGET_PACKAGE android.permission.POST_NOTIFICATIONS",
            )
        }
        val deadlineMs = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadlineMs) {
            dismissPermissionDialogIfPresent(device)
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
        val found = device.hasObject(By.res(TAG_LOGIN_GRID_SELECTOR)) ||
            device.wait(Until.hasObject(By.res(TAG_LOGIN_NAME_INPUT)), 2_000L)
        if (!found) {
            // Name what was actually on screen so the next failure is
            // diagnosable from CI logs instead of a bare assertion.
            val hierarchy = runCatching {
                val out = ByteArrayOutputStream()
                device.dumpWindowHierarchy(out)
                out.toString(Charsets.UTF_8.name())
            }.getOrDefault("<hierarchy dump failed>")
            Log.e(
                "BenchmarkConfig",
                "login screen not found; currentPackage=${device.currentPackageName} " +
                    "hierarchy[0..4000]=${hierarchy.take(4000)}",
            )
        }
        return found
    }

    /**
     * Selects the Local / MockGrid preset, populates credentials, submits login,
     * and waits for the Filament 3D viewport (`world_surface_view`) to appear.
     */
    fun loginToMockGridAndWaitForViewport(device: UiDevice): Boolean {
        if (device.hasObject(By.res(TAG_WORLD_SURFACE_VIEW))) {
            return true
        }
        if (!waitForLoginScreen(device)) {
            return false
        }

        val gridSelector = device.findObject(By.res(TAG_LOGIN_GRID_SELECTOR))
        if (gridSelector != null) {
            gridSelector.click()
            device.waitForIdle()
            val localOption =
                device.wait(Until.findObject(By.textContains(LOCAL_GRID_LABEL)), 5_000L)
            if (localOption != null) {
                localOption.click()
                device.waitForIdle()
            } else {
                val _ = device.pressBack()
                device.waitForIdle()
            }
        }

        val nameInput = device.findObject(By.res(TAG_LOGIN_NAME_INPUT))
        if (nameInput != null) {
            nameInput.click()
            nameInput.text = resolveAvatarName()
            device.waitForIdle()
        }

        val passwordInput = device.findObject(By.res(TAG_LOGIN_PASSWORD_INPUT))
        if (passwordInput != null) {
            passwordInput.click()
            passwordInput.text = resolveAvatarPassword()
            device.waitForIdle()
        }

        val submitButton = device.wait(Until.findObject(By.res(TAG_LOGIN_SUBMIT_BUTTON)), 5_000L)
        if (submitButton != null) {
            submitButton.click()
            device.waitForIdle()
        }

        return device.wait(Until.hasObject(By.res(TAG_WORLD_SURFACE_VIEW)), WORLD_READY_TIMEOUT_MS)
    }

    /**
     * Performs deterministic camera-pan gestures across the center of the 3D viewport
     * so `FrameTimingMetric` records frame durations under active Filament camera motion.
     */
    fun performViewportCameraPan(device: UiDevice) {
        val viewport = device.findObject(By.res(TAG_WORLD_SURFACE_VIEW))
        val bounds = viewport?.visibleBounds
        val centerX = bounds?.centerX() ?: (device.displayWidth / 2)
        val centerY = bounds?.centerY() ?: (device.displayHeight / 2)
        val spanX = ((bounds?.width() ?: device.displayWidth) * 0.30f).toInt().coerceAtLeast(80)
        val spanY = ((bounds?.height() ?: device.displayHeight) * 0.20f).toInt().coerceAtLeast(60)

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

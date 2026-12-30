package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.DeviceTierThresholds
import app.linkpoint.core.TestResetRegistry
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.ui.BuildStudioRecentSwatchSession
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeJ2kDecoder
import app.linkpoint.viewer.world.RenderBackendProbe
import kotlinx.coroutines.Dispatchers
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Robolectric JVM test [android.app.Application] override that skips native Filament and
 * `filamat-android` `.so` initialization while keeping [bugReporter], [host], and Coil wired.
 *
 * Returns a deterministic mid-range [DeviceHardwareProfile] so Robolectric's 16 MiB default
 * `ShadowActivityManager.memoryClass` does not silently force unrelated tests into `CONSTRAINED`.
 */
class TestLinkpointApp : LinkpointApp() {
    init {
        localeRefreshDispatcher = Dispatchers.Unconfined
        CrystalLoaderDefaults.defaultBounded = true
    }

    override fun probeDeviceHardwareProfile(): DeviceHardwareProfile = DeviceHardwareProfile(
        isLowRamDevice = false,
        totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
        memoryClassMb = 256,
        largeMemoryClassMb = 512,
        maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
    )

    override fun freeSpaceProviderOverride(): ((File) -> Long) = { 16L * DeviceTierThresholds.BYTES_PER_GIB }

    @Volatile
    var simulateNoExternalCacheDir: Boolean = false

    override fun getExternalCacheDir(): File? = if (simulateNoExternalCacheDir) null else super.getExternalCacheDir()

    override fun initNativeGraphics() {
        // Native Android .so libraries are not loaded on the host JVM.
    }

    private val testOutboxKey: SecretKey by lazy {
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    private val testSecretsKey: SecretKey by lazy {
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    override fun createPrefs(tierDefaults: DeviceTierDefaults): Prefs {
        val sp = getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        val secrets = SecretStore(sp, alias = "test_linkpoint_secrets") { testSecretsKey }
        return Prefs(
            context = this,
            deviceTierDefaults = tierDefaults,
            secrets = secrets,
        )
    }

    override fun onHostCreated(host: ViewerHost) {
        host.toneRotationDispatcher = Dispatchers.Unconfined
        host.offlineOutboxStore = OfflineOutboxStore(
            rootDir = File(filesDir, "offline_outbox"),
            keyProvider = { testOutboxKey },
        )
    }

    override fun onTerminate() {
        hostOrNull?.let { initializedHost ->
            runBestEffortTeardown { initializedHost.close() }
        }
        runBestEffortTeardown { RenderBackendProbe.resetGpuRendererCacheForTests() }
        runBestEffortTeardown { UpdateNotifications.activeRelease = null }
        runBestEffortTeardown { VoiceCallNotifications.clearTrackedNotificationsForTest() }
        runBestEffortTeardown { MobileMaterialCompiler.resetForTests() }
        runBestEffortTeardown { NativeJ2kDecoder.resetTelemetry() }
        runBestEffortTeardown { AppLocaleController.clearPendingConfigRefreshForTest() }
        runBestEffortTeardown { McpRuntime.resetForTesting() }
        runBestEffortTeardown { EventReminderStore.clearAllForTesting(this) }
        runBestEffortTeardown { ScheduledGroupNoticeCoordinator.resetForTesting() }
        runBestEffortTeardown { SessionPresenceStore.resetForTesting() }
        runBestEffortTeardown { WebViewLocaleGuard.resetForTest() }
        runBestEffortTeardown { BuildStudioRecentSwatchSession.clear() }
        runBestEffortTeardown { TestResetRegistry.drain() }
        super.onTerminate()
    }

    private inline fun runBestEffortTeardown(action: () -> Unit) {
        try {
            action()
        } catch (_: Throwable) {
            // Best-effort cleanup during Robolectric teardown.
        }
    }
}

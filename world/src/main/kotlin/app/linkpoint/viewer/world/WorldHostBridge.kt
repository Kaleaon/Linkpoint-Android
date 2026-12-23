package app.linkpoint.viewer.world

import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import android.view.View
import androidx.annotation.StringRes
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CancellationException
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

/** Semantic haptic cue emitted by `:world` components and fulfilled by the `:app` host. */
enum class WorldHapticCue {
    GESTURE_START,
    CHIP_TAP,
    SLIDER_STEP,
    CONFIRM,
    HUD_TAP,
}

/** Gizmo-specific haptic events emitted by `ViewportGizmoController` and mapped by `:app`. */
sealed class WorldGizmoHaptic {
    data object AxisSelect : WorldGizmoHaptic()

    data class SnapDetent(
        val isZeroCrossing: Boolean,
    ) : WorldGizmoHaptic()
}

/** Host-provided locale formatting contract used by `:world` labels, gizmos, and diagnostics. */
interface WorldLocaleFormatter {
    fun formatDecimal(
        value: Float,
        decimals: Int = 1,
        locale: Locale = Locale.getDefault(),
    ): String

    fun formatMeters(
        meters: Float,
        locale: Locale = Locale.getDefault(),
    ): String

    fun format(
        pattern: String,
        vararg args: Any?,
        locale: Locale = Locale.getDefault(),
    ): String
}

/** Default JVM locale formatter used when `:world` runs standalone without `:app` host wiring. */
object DefaultWorldLocaleFormatter : WorldLocaleFormatter {
    override fun formatDecimal(
        value: Float,
        decimals: Int,
        locale: Locale,
    ): String {
        val formatter =
            NumberFormat.getNumberInstance(locale).apply {
                minimumFractionDigits = decimals
                maximumFractionDigits = decimals
                isGroupingUsed = false
            }
        return formatter.format(value.toDouble())
    }

    override fun formatMeters(
        meters: Float,
        locale: Locale,
    ): String = "${formatDecimal(meters, decimals = 1, locale = locale)} m"

    override fun format(
        pattern: String,
        vararg args: Any?,
        locale: Locale,
    ): String = String.format(locale, pattern, *args)
}

/** Minimal renderer-error reporting contract implemented by `AutoBugReporter` in `:app`. */
fun interface WorldErrorReporter {
    fun captureRendererError(
        throwable: Throwable,
        title: String,
        syncToDisk: Boolean,
    )
}

/** Minimal preferences contract for GPU probe and Vulkan auto-fallback persistence. */
interface RenderBackendPrefs {
    var cachedGpuRenderer: String
    var cachedGpuRendererFingerprint: String
    var vulkanAutoFallbackFingerprint: String
    var vulkanAutoFallbackAppVersion: String
    var vulkanAutoFallbackReason: String
    var vulkanAutoFallbackDetail: String

    fun setVulkanAutoFallbackLatch(
        fingerprint: String,
        appVersion: String,
        reason: String,
        detail: String,
    )

    fun clearVulkanAutoFallbackLatch()
}

/** Minimal snapshot journal sink implemented by `SnapshotJournalStore` in `:app`. */
interface WorldSnapshotJournalSink {
    fun recordWorldSnapshot(
        accountScope: String,
        saved: SavedMediaStoreSnapshot,
        format: SnapshotFormat,
        is360Panorama: Boolean,
        metadata: SnapshotMetadata?,
        thumbnailBitmap: Bitmap? = null,
    )

    fun recordWorldSnapshotFromEncodedBytes(
        accountScope: String,
        saved: SavedMediaStoreSnapshot,
        format: SnapshotFormat,
        is360Panorama: Boolean,
        metadata: SnapshotMetadata?,
        encodedImageBytes: ByteArray,
    )
}

/** Pure `:core` shared-media (MOAP) tap evaluator used by `:world` HUD coordinators. */
object WorldSharedMediaTapEvaluator {
    data class ResolvedMediaFace(
        val faceIndex: Int,
        val entry: MediaEntry,
        val isPickedFace: Boolean,
    )

    sealed interface TapDecision {
        data class OpenSheet(
            val face: ResolvedMediaFace,
        ) : TapDecision

        data class FocusFace(
            val faceIndex: Int,
            val entry: MediaEntry,
        ) : TapDecision

        data object Fallthrough : TapDecision
    }

    fun listMediaFaces(obj: SimObject): List<Pair<Int, MediaEntry>> = obj.mediaEntries.mapIndexedNotNull { index, entry ->
        entry?.let { index to it }
    }

    fun shouldOpenSharedMediaOnFirstClick(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        settingAllows: Boolean = true,
    ): ResolvedMediaFace? {
        if (!settingAllows) return null
        val entry = obj.mediaEntries.getOrNull(pickedFaceIndex) ?: return null
        val shouldInteract =
            ObjectMediaPlayback.firstClickShouldInteract(
                focused = mediaImpl?.focused == true,
                firstClickInteract = entry.firstClickInteract,
                settingAllows = settingAllows,
            )
        return if (shouldInteract) {
            ResolvedMediaFace(
                faceIndex = pickedFaceIndex,
                entry = entry,
                isPickedFace = true,
            )
        } else {
            null
        }
    }

    fun shouldFocusSharedMediaOnFirstClick(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        settingAllows: Boolean = true,
    ): ResolvedMediaFace? {
        if (!settingAllows) return null
        val entry = obj.mediaEntries.getOrNull(pickedFaceIndex) ?: return null
        val shouldInteract =
            ObjectMediaPlayback.firstClickShouldInteract(
                focused = mediaImpl?.focused == true,
                firstClickInteract = entry.firstClickInteract,
                settingAllows = settingAllows,
            )
        return if (!shouldInteract) {
            ResolvedMediaFace(
                faceIndex = pickedFaceIndex,
                entry = entry,
                isPickedFace = true,
            )
        } else {
            null
        }
    }

    fun evaluateMediaTap(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        mediaEnabled: Boolean,
    ): TapDecision {
        if (!mediaEnabled) return TapDecision.Fallthrough
        val resolved =
            shouldOpenSharedMediaOnFirstClick(
                obj = obj,
                pickedFaceIndex = pickedFaceIndex,
                mediaImpl = mediaImpl,
                settingAllows = true,
            )
        if (resolved != null) return TapDecision.OpenSheet(resolved)
        val entry = obj.mediaEntries.getOrNull(pickedFaceIndex)
        return if (entry != null) {
            TapDecision.FocusFace(pickedFaceIndex, entry)
        } else {
            TapDecision.Fallthrough
        }
    }
}

/**
 * Safe-dispatch boundary for `:world` simulator actions that require an active connection.
 */
inline fun runConnectedWorldSessionAction(
    session: ViewerSession,
    action: () -> Unit,
): Boolean {
    if (session.state.value != ConnectionState.CONNECTED) {
        return false
    }
    val result = runCatching(action)
    val failure = result.exceptionOrNull()
    if (failure is CancellationException) throw failure
    if (failure is IllegalStateException) {
        return false
    }
    if (failure != null) throw failure
    return true
}

/**
 * Resolve the active [Surface] rotation (`ROTATION_0`, `ROTATION_90`, `ROTATION_180`, or
 * `ROTATION_270`) for the current window display without requiring a visual [Context].
 */
fun resolveWorldDisplayRotation(
    context: Context,
    hostView: View? = null,
): Int {
    hostView?.display?.rotation?.let { return it }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val contextRotation = runCatching { context.display.rotation }.getOrNull()
        if (contextRotation != null) return contextRotation
    }
    val displayManager = context.getSystemService(DisplayManager::class.java)
    return displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
}

/** String keys referenced by `:world` and bound to `:app`'s localized `R.string.*` catalog. */
enum class WorldStringKey(
    val fallbackText: String = "",
) {
    ENUM_ANTI_ALIASING_MODE_FXAA,
    ENUM_ANTI_ALIASING_MODE_FXAA_SHORT_LABEL,
    ENUM_ANTI_ALIASING_MODE_MSAA_4X,
    ENUM_ANTI_ALIASING_MODE_MSAA_4X_SHORT_LABEL,
    ENUM_ANTI_ALIASING_MODE_NONE,
    ENUM_ANTI_ALIASING_MODE_NONE_SHORT_LABEL,
    ENUM_ANTI_ALIASING_MODE_TAA,
    ENUM_ANTI_ALIASING_MODE_TAA_SHORT_LABEL,
    ENUM_FILAMENT_BACKEND_API_OPENGL_ES,
    ENUM_FILAMENT_BACKEND_API_OPENGL_ES_ENGINE_LABEL,
    ENUM_FILAMENT_BACKEND_API_VULKAN,
    ENUM_FILAMENT_BACKEND_API_VULKAN_ENGINE_LABEL,
    ENUM_FILAMENT_GRAPHICS_API_AUTO_SHORT_LABEL,
    ENUM_FILAMENT_GRAPHICS_API_OPENGL_ES_SHORT_LABEL,
    ENUM_FILAMENT_GRAPHICS_API_VULKAN_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_HIGH,
    ENUM_GRAPHICS_PRESET_HIGH_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_HIGH_SUMMARY,
    ENUM_GRAPHICS_PRESET_HIGH_ULTRA,
    ENUM_GRAPHICS_PRESET_HIGH_ULTRA_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_HIGH_ULTRA_SUMMARY,
    ENUM_GRAPHICS_PRESET_LOW,
    ENUM_GRAPHICS_PRESET_LOW_MID,
    ENUM_GRAPHICS_PRESET_LOW_MID_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_LOW_MID_SUMMARY,
    ENUM_GRAPHICS_PRESET_LOW_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_LOW_SUMMARY,
    ENUM_GRAPHICS_PRESET_MID,
    ENUM_GRAPHICS_PRESET_MID_HIGH,
    ENUM_GRAPHICS_PRESET_MID_HIGH_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_MID_HIGH_SUMMARY,
    ENUM_GRAPHICS_PRESET_MID_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_MID_SUMMARY,
    ENUM_GRAPHICS_PRESET_ULTRA,
    ENUM_GRAPHICS_PRESET_ULTRA_SHORT_LABEL,
    ENUM_GRAPHICS_PRESET_ULTRA_SUMMARY,
    ENUM_RENDER_ENGINE_BACKEND_FILAMENT_SHORT_LABEL,
    ENUM_RENDER_ENGINE_BACKEND_OPENGL_ES_SHORT_LABEL,
    ENUM_SNAPSHOT_FORMAT_JPEG,
    ENUM_SNAPSHOT_FORMAT_PNG,
    ENUM_SNAPSHOT_FORMAT_ULTRA_HDR,
    ENUM_SNAPSHOT_FRAMING_MODE_CROP,
    ENUM_SNAPSHOT_FRAMING_MODE_FIT,
    ENUM_SNAPSHOT_RESOLUTION_CUSTOM,
    ENUM_SNAPSHOT_RESOLUTION_HD_1080P,
    ENUM_SNAPSHOT_RESOLUTION_HI_RES_2K,
    ENUM_SNAPSHOT_RESOLUTION_NATIVE,
    ENUM_SNAPSHOT_RESOLUTION_PORTRAIT_4_5,
    ENUM_SNAPSHOT_RESOLUTION_SQUARE_1080,
    ENUM_SNAPSHOT_RESOLUTION_VERTICAL_9_16,
    ENUM_SSAO_QUALITY_HIGH,
    ENUM_SSAO_QUALITY_HIGH_SHORT_LABEL,
    ENUM_SSAO_QUALITY_LOW,
    ENUM_SSAO_QUALITY_LOW_SHORT_LABEL,
    ENUM_SSAO_QUALITY_MEDIUM,
    ENUM_SSAO_QUALITY_MEDIUM_SHORT_LABEL,
    ENUM_SSAO_QUALITY_OFF,
    ENUM_SSAO_QUALITY_OFF_SHORT_LABEL,
    ENUM_V_SYNC_MODE_ADAPTIVE,
    ENUM_V_SYNC_MODE_ADAPTIVE_SHORT_LABEL,
    ENUM_V_SYNC_MODE_ADAPTIVE_SUMMARY,
    ENUM_V_SYNC_MODE_LOW_LATENCY,
    ENUM_V_SYNC_MODE_LOW_LATENCY_SHORT_LABEL,
    ENUM_V_SYNC_MODE_LOW_LATENCY_SUMMARY,
    ENUM_V_SYNC_MODE_STRICT,
    ENUM_V_SYNC_MODE_STRICT_SHORT_LABEL,
    ENUM_V_SYNC_MODE_STRICT_SUMMARY,
    ENUM_VIDEO_RESOLUTION_FHD_1080P,
    ENUM_VIDEO_RESOLUTION_HD_720P,
    ENUM_VIDEO_RESOLUTION_PORTRAIT_4_5,
    ENUM_VIDEO_RESOLUTION_SD_480P,
    ENUM_VIDEO_RESOLUTION_SQUARE_1_1,
    ENUM_VIDEO_RESOLUTION_VERTICAL_9_16,
    FILAMENT_API_AUTO_NAME,
    FILAMENT_API_AUTO_SUBTITLE,
    FILAMENT_API_OPENGL_ES_NAME,
    FILAMENT_API_OPENGL_ES_SUBTITLE,
    FILAMENT_API_VULKAN_NAME,
    FILAMENT_API_VULKAN_SUBTITLE,
    FRAME_RATE_CAP_24,
    FRAME_RATE_CAP_30,
    FRAME_RATE_CAP_45,
    FRAME_RATE_CAP_60,
    FRAME_RATE_CAP_AUTO,
    RENDER_ENGINE_FILAMENT_NAME,
    RENDER_ENGINE_FILAMENT_SUBTITLE,
    RENDER_ENGINE_GLES_NAME,
    RENDER_ENGINE_GLES_SUBTITLE,
    SETTINGS_GRAPHICS_VSYNC_BADGE_ADAPT,
    SETTINGS_GRAPHICS_VSYNC_BADGE_ECO,
    SETTINGS_GRAPHICS_VSYNC_BADGE_GAME_ECO,
    SETTINGS_GRAPHICS_VSYNC_BADGE_LOW_LATENCY,
    SETTINGS_GRAPHICS_VSYNC_BADGE_PIP,
    SETTINGS_GRAPHICS_VSYNC_BADGE_SAVER,
    SETTINGS_GRAPHICS_VSYNC_BADGE_STRICT,
    SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_CAP,
    SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_LOAD,
    SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_LOW_BATTERY,
    SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_SAVER,
    SETTINGS_GRAPHICS_VSYNC_BADGE_SUFFIX_THERMAL,
    SETTINGS_GRAPHICS_VSYNC_BADGE_THERMAL,
    SHELL_BUG_REPORT_SNAPSHOT_SOURCE_ATTACHED_IMAGE,
    SHELL_BUG_REPORT_SNAPSHOT_SOURCE_LIVE_VIEWPORT,
    SHELL_BUG_REPORT_SNAPSHOT_SOURCE_VIEWPORT,
    WORLD_A11Y_DISTANCE_METERS("%1\$s meters"),
    WORLD_A11Y_OBJECT_FALLBACK("Object #%1\$d"),
    WORLD_A11Y_RESIDENT_FALLBACK("Resident #%1\$d"),
    WORLD_A11Y_ROLE_INTERACTIVE_OBJECT("Interactive object"),
    WORLD_A11Y_ROLE_OBJECT("Object"),
    WORLD_A11Y_ROLE_RESIDENT("Resident"),
    WORLD_A11Y_TARGET_LABEL("%1\$s, %2\$s, %3\$s"),
    WORLD_VIDEO_ERROR_ENCODER_DRAIN_FAILED("Video encoder drain failed"),
    WORLD_VIDEO_ERROR_ENCODER_FAILED("Video encoder failed"),
    WORLD_VIDEO_ERROR_ENCODER_INIT_FAILED("Video encoder initialization failed"),
    WORLD_VIDEO_ERROR_ENCODER_WORKER_UNAVAILABLE("Video encoder worker unavailable"),
    WORLD_VIDEO_ERROR_FINALIZE_FAILED("Video finalize failed"),
    WORLD_VIDEO_ERROR_REPLAY_ENCODER_INIT_FAILED("Replay encoder initialization failed"),
    WORLD_VIDEO_ERROR_REPLAY_SAVE_WORKER_UNAVAILABLE("Replay save worker unavailable"),
    WORLD_VIDEO_ERROR_SAVE_FAILED("Could not save video clip"),
    WORLD_VIDEO_ERROR_SAVE_FAILED_MOVIES("Could not save video clip to Movies/Linkpoint"),
    WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED("Could not save replay clip"),
    WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED_MOVIES("Could not save replay clip to Movies/Linkpoint"),
    WORLD_VIDEO_ERROR_STORAGE_RECORD("Not enough free storage to record video (at least %1\$d MB free required)"),
    WORLD_VIDEO_ERROR_STORAGE_SAVE_REPLAY("Not enough free storage to save replay (at least %1\$d MB free required)"),
    WORLD_VIEWPORT_3D_CD("3D World Viewport"),
}

/** Provider mapping [WorldStringKey] to Android `@StringRes` IDs owned by `:app`. */
fun interface WorldStringResourceProvider {
    @StringRes
    fun resId(key: WorldStringKey): Int
}

/**
 * Process-wide bridge allowing `:world` to invoke `:app`-owned UI/haptics, locale formatting,
 * preferences, and localized `@StringRes` catalogs without depending on `:app`.
 */
object WorldHostBridge {
    private const val FALLBACK_RES_ID_BASE: Int = 0x7F990000

    @Volatile
    private var appBridgeDiscoveryAttempted: Boolean = false

    @Volatile
    private var installed: Boolean = false

    @Volatile
    private var hapticHandler: (View?, WorldHapticCue, Boolean) -> Unit = { _, _, _ -> }

    @Volatile
    private var localeFormatterImpl: WorldLocaleFormatter = DefaultWorldLocaleFormatter

    @Volatile
    private var renderBackendPrefsFactoryImpl: (Context) -> RenderBackendPrefs? = { null }

    @Volatile
    private var stringProviderImpl: WorldStringResourceProvider? = null

    @Volatile
    private var appVersionTokenProviderImpl: (Context?) -> String = { "" }

    fun install(
        performHaptic: (View?, WorldHapticCue, Boolean) -> Unit,
        localeFormatter: WorldLocaleFormatter,
        renderBackendPrefsFactory: (Context) -> RenderBackendPrefs?,
        stringProvider: WorldStringResourceProvider,
        appVersionTokenProvider: (Context?) -> String = { "" },
    ) {
        hapticHandler = performHaptic
        localeFormatterImpl = localeFormatter
        renderBackendPrefsFactoryImpl = renderBackendPrefsFactory
        stringProviderImpl = stringProvider
        appVersionTokenProviderImpl = appVersionTokenProvider
        installed = true
        appBridgeDiscoveryAttempted = true
    }

    private fun ensureDiscovered() {
        if (installed || appBridgeDiscoveryAttempted) return
        synchronized(this) {
            if (installed || appBridgeDiscoveryAttempted) return
            appBridgeDiscoveryAttempted = true
            val _ =
                runCatching {
                    val clazz = Class.forName("app.linkpoint.viewer.world.AppWorldHostBridge")
                    val method = clazz.getMethod("installIfNeeded")
                    val _ = method.invoke(null)
                }
        }
    }

    fun performHaptic(
        view: View?,
        cue: WorldHapticCue,
        enabled: Boolean,
    ) {
        ensureDiscovered()
        hapticHandler(view, cue, enabled)
    }

    val localeFormatter: WorldLocaleFormatter
        get() {
            ensureDiscovered()
            return localeFormatterImpl
        }

    fun resolveRenderBackendPrefs(context: Context): RenderBackendPrefs? {
        ensureDiscovered()
        return runCatching { renderBackendPrefsFactoryImpl(context) }.getOrNull()
    }

    fun resolveAppVersionToken(context: Context?): String {
        ensureDiscovered()
        return runCatching { appVersionTokenProviderImpl(context) }.getOrDefault("")
    }

    @StringRes
    fun stringRes(key: WorldStringKey): Int {
        ensureDiscovered()
        return stringProviderImpl?.resId(key) ?: (FALLBACK_RES_ID_BASE + key.ordinal)
    }

    fun getString(
        context: Context,
        key: WorldStringKey,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val provider = stringProviderImpl
        if (provider != null) {
            val id = provider.resId(key)
            val resolved =
                runCatching {
                    if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
                }.getOrNull()
            if (resolved != null) return resolved
        }
        val template = key.fallbackText.ifEmpty { key.name }
        return if (args.isEmpty()) {
            template
        } else {
            runCatching { String.format(Locale.getDefault(), template, *args) }.getOrDefault(template)
        }
    }
}

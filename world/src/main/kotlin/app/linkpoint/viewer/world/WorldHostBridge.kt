package app.linkpoint.viewer.world

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import android.view.View
import androidx.annotation.PluralsRes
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
        isOwner: Boolean = false,
        isGroupMember: Boolean = false,
    ): ResolvedMediaFace? = ObjectMediaPlayback.shouldOpenSharedMediaOnFirstClick(
        obj = obj,
        pickedFaceIndex = pickedFaceIndex,
        mediaImpl = mediaImpl,
        settingAllows = settingAllows,
        isOwner = isOwner,
        isGroupMember = isGroupMember,
    )?.let {
        ResolvedMediaFace(
            faceIndex = it.faceIndex,
            entry = it.entry,
            isPickedFace = it.isPickedFace,
        )
    }

    fun shouldFocusSharedMediaOnFirstClick(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        settingAllows: Boolean = true,
        isOwner: Boolean = false,
        isGroupMember: Boolean = false,
    ): ResolvedMediaFace? = ObjectMediaPlayback.shouldFocusSharedMediaOnFirstClick(
        obj = obj,
        pickedFaceIndex = pickedFaceIndex,
        mediaImpl = mediaImpl,
        settingAllows = settingAllows,
        isOwner = isOwner,
        isGroupMember = isGroupMember,
    )?.let {
        ResolvedMediaFace(
            faceIndex = it.faceIndex,
            entry = it.entry,
            isPickedFace = it.isPickedFace,
        )
    }

    fun evaluateMediaTap(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        mediaEnabled: Boolean,
        isOwner: Boolean = false,
        isGroupMember: Boolean = false,
    ): TapDecision = when (
        val decision = ObjectMediaPlayback.evaluateMediaTap(
            obj = obj,
            pickedFaceIndex = pickedFaceIndex,
            mediaImpl = mediaImpl,
            mediaEnabled = mediaEnabled,
            isOwner = isOwner,
            isGroupMember = isGroupMember,
        )
    ) {
        is ObjectMediaPlayback.MediaTapDecision.OpenSheet -> TapDecision.OpenSheet(
            ResolvedMediaFace(
                faceIndex = decision.face.faceIndex,
                entry = decision.face.entry,
                isPickedFace = decision.face.isPickedFace,
            ),
        )

        is ObjectMediaPlayback.MediaTapDecision.FocusFace -> TapDecision.FocusFace(
            faceIndex = decision.faceIndex,
            entry = decision.entry,
        )

        ObjectMediaPlayback.MediaTapDecision.Fallthrough -> TapDecision.Fallthrough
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
    WORLD_RENDER_METADATA_LOD("LOD %1\$s"),
    WORLD_RENDER_METADATA_LOD_HIGH("3 (High)"),
    WORLD_RENDER_METADATA_LOD_LOW("1 (Low)"),
    WORLD_RENDER_METADATA_LOD_MED("2 (Med)"),
    WORLD_RENDER_METADATA_LOD_MIN("0 (Min)"),
    WORLD_RENDER_METADATA_TEXTURE_DENSITY("%1\$d px/m"),
    WORLD_RENDER_METADATA_TRIS_K("%1\$sk tris"),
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

/** Plural keys referenced by `:world` and bound to `:app`'s localized `R.plurals.*` catalog. */
enum class WorldPluralKey(
    val fallbackOne: String,
    val fallbackOther: String,
) {
    WORLD_RENDER_METADATA_TRIS("%1\$d tri", "%1\$d tris"),
}

/** Provider mapping [WorldPluralKey] to Android `@PluralsRes` IDs owned by `:app`. */
fun interface WorldPluralResourceProvider {
    @PluralsRes
    fun resId(key: WorldPluralKey): Int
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
    private var pluralProviderImpl: WorldPluralResourceProvider? = null

    @Volatile
    private var appVersionTokenProviderImpl: (Context?) -> String = { "" }

    @Volatile
    private var wrapLocalizedContextImpl: (Context) -> Context = { it }

    fun install(
        performHaptic: (View?, WorldHapticCue, Boolean) -> Unit,
        localeFormatter: WorldLocaleFormatter,
        renderBackendPrefsFactory: (Context) -> RenderBackendPrefs?,
        stringProvider: WorldStringResourceProvider,
        appVersionTokenProvider: (Context?) -> String = { "" },
        wrapLocalizedContext: (Context) -> Context = { it },
        pluralProvider: WorldPluralResourceProvider? = null,
    ) {
        hapticHandler = performHaptic
        localeFormatterImpl = localeFormatter
        renderBackendPrefsFactoryImpl = renderBackendPrefsFactory
        stringProviderImpl = stringProvider
        appVersionTokenProviderImpl = appVersionTokenProvider
        wrapLocalizedContextImpl = wrapLocalizedContext
        pluralProviderImpl = pluralProvider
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

    fun wrapLocalizedContext(context: Context): Context {
        ensureDiscovered()
        return runCatching { wrapLocalizedContextImpl(context) }.getOrDefault(context)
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
            val localizedContext = wrapLocalizedContext(context)
            val resolved =
                runCatching {
                    if (args.isEmpty()) localizedContext.getString(id) else localizedContext.getString(id, *args)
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

    fun getQuantityString(
        context: Context,
        key: WorldPluralKey,
        quantity: Int,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val provider = pluralProviderImpl
        if (provider != null) {
            val id = provider.resId(key)
            val localizedContext = wrapLocalizedContext(context)
            val resolved =
                runCatching {
                    localizedContext.resources.getQuantityString(id, quantity, *args)
                }.getOrNull()
            if (resolved != null) return resolved
        }
        val template = if (quantity == 1) key.fallbackOne else key.fallbackOther
        return if (args.isEmpty()) {
            template
        } else {
            runCatching { String.format(Locale.getDefault(), template, *args) }.getOrDefault(template)
        }
    }
}

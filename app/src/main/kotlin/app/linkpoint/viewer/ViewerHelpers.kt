package app.linkpoint.viewer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import android.view.View
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.ui.NavDestination
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Resolve the active [Surface] rotation (`ROTATION_0`, `ROTATION_90`, `ROTATION_180`, or
 * `ROTATION_270`) for the current window display without requiring a visual [Context] to be
 * retained by sensor/system-service consumers.
 *
 * Resolution priority:
 * 1. Attached [hostView]'s [View.getDisplay] (API 29+).
 * 2. Visual [context]'s [Context.getDisplay] on API 30+ (safely ignoring
 *    [UnsupportedOperationException] thrown by non-visual `Application` contexts).
 * 3. [DisplayManager.getDisplay] for [Display.DEFAULT_DISPLAY].
 * 4. [Surface.ROTATION_0] fallback.
 */
internal fun resolveActiveDisplayRotation(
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

internal fun PackageManager.getPackageInfoCompat(
    packageName: String,
    flags: Int = 0,
): PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    getPackageInfo(packageName, flags)
}

internal fun PackageManager.getPackageArchiveInfoCompat(
    archiveFilePath: String,
    flags: Int = 0,
): PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getPackageArchiveInfo(archiveFilePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    getPackageArchiveInfo(archiveFilePath, flags)
}

internal fun PackageManager.queryIntentServicesCompat(
    intent: Intent,
    flags: Int = 0,
): List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    queryIntentServices(intent, flags)
}

/**
 * Pure, JVM-testable Picture-in-Picture eligibility and viewport lifecycle rules.
 *
 * PiP is only enabled when the resident is actively connected (or reconnecting) on [NavDestination.WORLD],
 * has opted into Picture-in-Picture in Settings, and the device supports Android PiP.
 */
object PictureInPicturePolicy {
    const val ASPECT_RATIO_NUMERATOR = 16
    const val ASPECT_RATIO_DENOMINATOR = 9
    const val ACTION_RESTORE_FULLSCREEN = "app.linkpoint.viewer.action.PIP_RESTORE_FULLSCREEN"
    const val REQ_PIP_RESTORE_FULLSCREEN = 4201

    fun isEligible(
        connectionState: ConnectionState,
        activeAppTab: String,
        settingEnabled: Boolean,
        deviceSupported: Boolean = true,
    ): Boolean {
        if (!deviceSupported || !settingEnabled) return false
        val loggedIn = connectionState == ConnectionState.CONNECTED ||
            connectionState == ConnectionState.RECONNECTING
        if (!loggedIn) return false
        return activeAppTab.equals(NavDestination.WORLD.name, ignoreCase = true)
    }

    /**
     * Determines whether the 3D World viewport should actively render frames.
     *
     * Android moves an Activity in Picture-in-Picture into the `STARTED` (paused, not `RESUMED`)
     * lifecycle state. Keeping rendering active while `isStarted && isInPictureInPictureMode`
     * prevents black/frozen frames in PiP while still stopping cleanly on `ON_STOP`.
     */
    fun shouldRenderWorldViewport(
        isActive: Boolean,
        isResumed: Boolean,
        isStarted: Boolean,
        isInPictureInPictureMode: Boolean,
    ): Boolean = isActive && (isResumed || (isStarted && isInPictureInPictureMode))
}

/** Resolved installed application version metadata. */
data class AppVersionInfo(
    val versionName: String,
    val versionCode: Int,
)

/**
 * Reads the installed APK's `versionName` and `versionCode` from Android's
 * [PackageInfo] so release builds can inject per-run versions into the manifest
 * without changing `BuildConfig` (preserving Gradle build and configuration caches).
 *
 * Falls back to [BuildConfig.VERSION_NAME] / [BuildConfig.VERSION_CODE] when
 * running in JVM unit tests or when package metadata is unavailable.
 */
object AppVersion {
    fun read(context: Context?): AppVersionInfo {
        if (context == null) return fallback()
        val info =
            runCatching {
                val pm = context.packageManager ?: return@runCatching null
                val pkg = context.packageName ?: return@runCatching null
                pm.getPackageInfoCompat(pkg, 0)
            }.getOrNull()
        return fromPackageInfo(info)
    }

    internal fun fromPackageInfo(
        info: PackageInfo?,
        fallbackName: String = BuildConfig.VERSION_NAME,
        fallbackCode: Int = BuildConfig.VERSION_CODE,
    ): AppVersionInfo {
        if (info == null) return AppVersionInfo(fallbackName, fallbackCode)
        val name = info.versionName?.takeIf { it.isNotBlank() } ?: fallbackName
        val code = info.longVersionCode.toInt().takeIf { it > 0 } ?: fallbackCode
        return AppVersionInfo(name, code)
    }

    private fun fallback(): AppVersionInfo = AppVersionInfo(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
    )
}

internal const val REZ_MATCH_RADIUS_METERS = 6.0f

/**
 * Selects the newly rezzed box owned by [selfId]. Never falls back to objects owned by other
 * residents: requires `ownerId == selfId` and either a case-insensitive name match or proximity
 * within [maxDistanceMeters] of [rezTarget].
 */
internal fun selectRezzedBoxCandidate(
    candidates: List<SimObject>,
    selfId: UUID?,
    boxName: String,
    objectProperties: Map<UUID, ObjectPropertiesInfo>,
    rezTarget: Vec3?,
    maxDistanceMeters: Float = REZ_MATCH_RADIUS_METERS,
): SimObject? {
    if (selfId == null) return null
    val owned = candidates.filter { obj ->
        val propsOwner = obj.fullId?.let { objectProperties[it]?.ownerId }
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        val effectiveOwner = propsOwner ?: obj.ownerId
        effectiveOwner == selfId
    }
    if (owned.isEmpty()) return null
    owned.firstOrNull { obj ->
        val propsName = obj.fullId?.let { objectProperties[it]?.name }
        propsName != null && propsName.equals(boxName, ignoreCase = true)
    }?.let { return it }
    if (rezTarget != null) {
        val maxDistSq = maxDistanceMeters * maxDistanceMeters
        return owned
            .mapNotNull { obj ->
                val dx = obj.position.x - rezTarget.x
                val dy = obj.position.y - rezTarget.y
                val dz = obj.position.z - rezTarget.z
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq <= maxDistSq) obj to distSq else null
            }
            .minByOrNull { it.second }
            ?.first
    }
    return null
}

/**
 * In-memory session-scoped store of dismissed 1-to-1 IM threads owned by [ViewerHost].
 *
 * Maps each dismissed peer's [UUID] to the latest message timestamp observed when the thread
 * was closed. Same-account reconnects preserve dismissed state; switching accounts or logging
 * out clears it. Never deletes persisted [app.linkpoint.viewer.data.ChatLogStore] history.
 */
class ImDismissedThreadStore {
    private val accountLock = Any()
    private var boundAccountKey: String? = null

    private val _dismissedAtMs = MutableStateFlow<Map<UUID, Long>>(emptyMap())
    val dismissedAtMs: StateFlow<Map<UUID, Long>> = _dismissedAtMs.asStateFlow()

    fun dismiss(peerId: UUID, timestampMs: Long) {
        _dismissedAtMs.update { current ->
            val existing = current[peerId]
            val targetTimestamp = if (existing != null) maxOf(existing, timestampMs) else timestampMs
            if (existing == targetTimestamp) current else current + (peerId to targetTimestamp)
        }
    }

    fun reopen(peerId: UUID) {
        _dismissedAtMs.update { current ->
            if (peerId !in current) current else current - peerId
        }
    }

    fun clearAll() {
        synchronized(accountLock) {
            boundAccountKey = null
            _dismissedAtMs.value = emptyMap()
        }
    }

    /**
     * Binds the store to the connected resident account key.
     *
     * Same-account reconnects preserve existing dismissed threads; connecting under a different
     * account clears all previously dismissed threads.
     */
    fun bindAccount(accountKey: String) {
        val normalized = accountKey.trim()
        if (normalized.isEmpty()) return
        synchronized(accountLock) {
            val previous = boundAccountKey
            if (previous != null && previous != normalized) {
                _dismissedAtMs.value = emptyMap()
            }
            boundAccountKey = normalized
        }
    }
}

/**
 * Strictly in-memory session-override state for the one-tap Grief Panic Shield.
 *
 * Never mutates persisted user preferences (`Prefs`): toggling the shield off restores the
 * resident's saved particle cap, 3D audio settings, and `maxAvatarComplexity` cleanly.
 *
 * Guardrails:
 * - Never suppresses worn local HUD sounds (`SoundScene` keeps `nonSpatial` HUD channels active).
 * - Never clamps or JellyDolls the resident's own avatar (`isSelf` always takes precedence).
 */
data class GriefPanicShieldState(
    val active: Boolean = false,
) {
    /** Effective global particle budget without mutating saved render optimization preferences. */
    fun effectiveMaxParticles(savedMaxParticles: Int): Int = if (active) 0 else savedMaxParticles

    /** Whether non-HUD 3D world sounds should be silenced while keeping worn local HUD audio active. */
    val effectiveMuteNonHud3dSounds: Boolean
        get() = active

    /** Whether all non-self avatars should be forced to JellyDoll impostors on the next frame. */
    val effectiveForceJellyDollNonSelf: Boolean
        get() = active

    /**
     * Saved `maxAvatarComplexity` ceiling is never mutated while Panic Shield is active;
     * non-self clamping uses [effectiveForceJellyDollNonSelf] so disabling restores the exact
     * saved ARC ceiling.
     */
    fun effectiveMaxAvatarComplexity(savedMaxComplexity: Int): Int = savedMaxComplexity
}

/**
 * Stateful strictly-in-memory controller backing [ViewerHost.griefPanicShieldState].
 *
 * Modeled on [PrivacyShieldController], keeping all panic overrides ephemeral to the active
 * session so disabling the shield restores prior saved settings cleanly.
 */
class GriefPanicShieldController(
    private val onStateChanged: (GriefPanicShieldState) -> Unit = {},
) {
    private val _state = MutableStateFlow(GriefPanicShieldState())
    val state: StateFlow<GriefPanicShieldState> = _state.asStateFlow()

    val isActive: Boolean
        get() = _state.value.active

    fun setActive(active: Boolean) {
        var changed = false
        var updated = _state.value
        _state.update { current ->
            if (current.active == active) {
                changed = false
                updated = current
                return@update current
            }
            changed = true
            updated = current.copy(active = active)
            updated
        }
        if (changed) {
            onStateChanged(updated)
        }
    }

    fun toggle(): Boolean {
        val next = !_state.value.active
        setActive(next)
        return next
    }

    fun reset() {
        setActive(false)
    }
}

/**
 * Shared helper that wraps any Android [Context] with the active per-app locale without
 * requiring `androidx.appcompat` or migrating [MainActivity] away from `FragmentActivity`
 * or [BubbleChatActivity] away from `ComponentActivity`.
 *
 * Delegates all locale reads, writes, platform reconciliation, and context wrapping to
 * [AppLocaleController] backed canonically by `Prefs.KEY_APP_LANGUAGE_TAG`.
 */
object LocalizedContextProvider {
    /**
     * Wraps [context] with the stored per-app locale on API 26–32, or returns [context]
     * unchanged on API 33+ where the platform `LocaleManager` already propagates per-app locales.
     */
    fun wrap(context: Context): Context = AppLocaleController.wrapContext(context)

    /**
     * Resolves the active locale tag string for [context] (used for locale-change detection and
     * notification channel re-registration).
     */
    fun activeLocaleTag(context: Context): String = AppLocaleController.activeLocaleTag(context)

    /**
     * Persists a new in-app locale selection through [AppLocaleController] and coordinates
     * [LocaleRefreshCoordinator.refresh] so notification channels, active foreground notifications,
     * the Glance widget, and Quick Settings tiles update with the new locale.
     *
     * Pass `null` or a blank string to revert to the system default language.
     */
    fun setAppLocale(context: Context, languageTags: String?) {
        AppLocaleController.setAppLocale(context, languageTags)
    }

    /** Reads the stored canonical app locale tag (empty string means follow system default). */
    fun readStoredLocaleTags(context: Context): String = AppLocaleController.readStoredTag(context)

    internal fun normalizeLanguageTags(raw: String?): String = raw
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.joinToString(",")
        .orEmpty()

    internal fun wrapInternal(
        context: Context,
        sdkInt: Int,
        storedLocaleTagsProvider: () -> String,
        createConfigContext: (Context, String) -> Context,
    ): Context {
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ delegates per-app locale propagation to system LocaleManager without
            // manual Configuration overrides.
            return context
        }
        val storedTags = normalizeLanguageTags(storedLocaleTagsProvider())
        if (storedTags.isEmpty()) return context
        return runCatching { createConfigContext(context, storedTags) }.getOrDefault(context)
    }

    internal fun activeLocaleTagInternal(
        sdkInt: Int,
        systemLocaleManagerTagsProvider: () -> String,
        storedLocaleTagsProvider: () -> String,
        contextConfigTagsProvider: () -> String,
        defaultLocaleTagProvider: () -> String,
    ): String {
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            val managerTags = normalizeLanguageTags(systemLocaleManagerTagsProvider())
            if (managerTags.isNotEmpty()) return managerTags
        } else {
            val storedTags = normalizeLanguageTags(storedLocaleTagsProvider())
            if (storedTags.isNotEmpty()) return storedTags
        }
        val configTags = normalizeLanguageTags(contextConfigTagsProvider())
        if (configTags.isNotEmpty()) return configTags
        return normalizeLanguageTags(defaultLocaleTagProvider()).ifEmpty { "und" }
    }
}

package app.linkpoint.viewer.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.core.content.edit
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.login.Grid
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Persistence abstraction for per-profile last-used epoch timestamps so [GridWebViewStorageManager]
 * preserves LRU eviction order across app restarts while remaining pure-JVM testable.
 */
internal interface ProfileLruStore {
    fun load(): Map<String, Long>

    fun save(timestamps: Map<String, Long>)
}

internal class InMemoryProfileLruStore(
    initial: Map<String, Long> = emptyMap(),
) : ProfileLruStore {
    private val map = LinkedHashMap<String, Long>(initial)

    override fun load(): Map<String, Long> = LinkedHashMap(map)

    override fun save(timestamps: Map<String, Long>) {
        map.clear()
        map.putAll(timestamps)
    }
}

internal class SharedPreferencesProfileLruStore(
    private val prefs: SharedPreferences,
) : ProfileLruStore {
    override fun load(): Map<String, Long> {
        val result = LinkedHashMap<String, Long>()
        for ((key, value) in prefs.all) {
            if (GridWebViewStorageManager.isGridProfileName(key) && value is Long && value > 0L) {
                result[key] = value
            }
        }
        return result
    }

    override fun save(timestamps: Map<String, Long>) {
        val existingKeys = prefs.all.keys
        prefs.edit {
            for (key in existingKeys) {
                if (key !in timestamps) {
                    val _ = remove(key)
                }
            }
            for ((key, ts) in timestamps) {
                val _ = putLong(key, ts)
            }
        }
    }

    companion object {
        const val PREFS_FILE_NAME: String = "linkpoint_webview_profile_lru"

        fun fromContext(context: Context): SharedPreferencesProfileLruStore = SharedPreferencesProfileLruStore(
            context.getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE),
        )
    }
}

/**
 * Abstraction over AndroidX WebKit multi-profile APIs and legacy default WebView storage so
 * [GridWebViewStorageManager] can be tested deterministically in JVM and Robolectric tests.
 */
internal interface WebViewProfileBackend {
    fun isMultiProfileSupported(): Boolean

    fun setProfile(webView: WebView, profileName: String)

    fun getAllProfileNames(): List<String>

    fun clearProfileData(profileName: String)

    fun deleteProfile(profileName: String): Boolean

    fun clearDefaultProfileData()

    fun clearWebViewHttpCache(webView: WebView)
}

/**
 * Production [WebViewProfileBackend] backed by AndroidX WebKit [WebViewCompat], [ProfileStore],
 * and [WebViewFeature.MULTI_PROFILE]. All platform calls are guarded so devices without an active
 * WebView provider or multi-profile support fail safely without throwing.
 */
internal object AndroidXWebViewProfileBackend : WebViewProfileBackend {
    private const val TAG = "GridWebViewStorage"

    override fun isMultiProfileSupported(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    }.getOrDefault(false)

    override fun setProfile(webView: WebView, profileName: String) {
        val _ = runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                WebViewCompat.setProfile(webView, profileName)
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to bind WebView profile '$profileName': ${err.message}")
        }
    }

    override fun getAllProfileNames(): List<String> = runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().allProfileNames
        } else {
            emptyList()
        }
    }.getOrElse { err ->
        Log.w(TAG, "Failed to list WebView profiles: ${err.message}")
        emptyList()
    }

    override fun clearProfileData(profileName: String) {
        val _ = runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
            val profile = ProfileStore.getInstance().getProfile(profileName) ?: return
            profile.cookieManager.removeAllCookies(null)
            profile.cookieManager.flush()
            profile.webStorage.deleteAllData()
        }.onFailure { err ->
            Log.w(TAG, "Failed to clear WebView profile '$profileName': ${err.message}")
        }
    }

    override fun deleteProfile(profileName: String): Boolean = runCatching {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            false
        } else {
            ProfileStore.getInstance().deleteProfile(profileName)
        }
    }.getOrElse { err ->
        Log.w(TAG, "Failed to delete WebView profile '$profileName': ${err.message}")
        false
    }

    override fun clearDefaultProfileData() {
        val _ = runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }.onFailure { err ->
            Log.w(TAG, "Failed to clear default CookieManager: ${err.message}")
        }
        val _ = runCatching {
            WebStorage.getInstance().deleteAllData()
        }.onFailure { err ->
            Log.w(TAG, "Failed to clear default WebStorage: ${err.message}")
        }
    }

    override fun clearWebViewHttpCache(webView: WebView) {
        val _ = runCatching {
            webView.clearCache(true)
        }.onFailure { err ->
            Log.w(TAG, "Failed to clear WebView HTTP cache: ${err.message}")
        }
    }
}

/**
 * Centralizes per-grid WebView storage isolation using AndroidX WebKit multi-profile support.
 *
 * - Maps each [GridCacheKey] to a deterministic profile name `grid_<key>`.
 * - Tracks live [WebView] instances per profile so `ProfileStore.deleteProfile` is never called
 *   while a WebView is attached; deletion is deferred until the last bound WebView is disposed.
 * - Ensures all WebView, [ProfileStore], [CookieManager], and [WebStorage] operations run on the
 *   Android main thread.
 * - When [WebViewFeature.MULTI_PROFILE] is unavailable, falls back to purging default WebView
 *   cookies, DOM storage, and HTTP cache on grid switches, cache clears, and custom grid deletions.
 */
class GridWebViewStorageManager internal constructor(
    initialGridKey: String = GridCacheKey.DEFAULT,
    internal var backend: WebViewProfileBackend = AndroidXWebViewProfileBackend,
    private val mainThreadExecutor: (Runnable) -> Unit = ::runOnAndroidMainThread,
    maxProfiles: Int = DeviceTierDefaults.STANDARD_MAX_WEBVIEW_PROFILES,
    private val lruStore: ProfileLruStore = InMemoryProfileLruStore(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val webViewDataDirProvider: () -> File? = { null },
) {
    constructor(
        initialGridKey: String = GridCacheKey.DEFAULT,
        maxProfiles: Int = DeviceTierDefaults.STANDARD_MAX_WEBVIEW_PROFILES,
        context: Context? = null,
    ) : this(
        initialGridKey = initialGridKey,
        backend = AndroidXWebViewProfileBackend,
        mainThreadExecutor = ::runOnAndroidMainThread,
        maxProfiles = maxProfiles,
        lruStore = context?.let { SharedPreferencesProfileLruStore.fromContext(it) } ?: InMemoryProfileLruStore(),
        clockMs = System::currentTimeMillis,
        webViewDataDirProvider = { context?.let { File(it.dataDir, WEBVIEW_DATA_DIR_NAME) } },
    )

    @Volatile
    private var maxProfiles: Int = maxProfiles.coerceAtLeast(0)

    internal val currentMaxProfiles: Int get() = maxProfiles

    /**
     * Update the maximum retained `grid_*` WebView profile count in place and schedule excess
     * inactive profile cleanup on the main thread when lowered.
     */
    fun updateMaxProfiles(newMaxProfiles: Int) {
        val clamped = newMaxProfiles.coerceAtLeast(0)
        val previous = maxProfiles
        maxProfiles = clamped
        if (clamped < previous && clamped > 0) {
            mainThreadExecutor(
                Runnable {
                    if (!backend.isMultiProfileSupported()) return@Runnable
                    val activeProfile = synchronized(lock) { profileNameForGridKey(lastFallbackGridKey) }
                    enforceProfileCapOnMainThread(protectedProfileName = activeProfile)
                },
            )
        }
    }

    private val lock = Any()
    private val activeWebViewsByProfile = LinkedHashMap<String, MutableList<WeakReference<WebView>>>()
    private val pendingDeleteProfiles = LinkedHashSet<String>()
    private val profileLastUsedMs = LinkedHashMap<String, Long>().apply {
        putAll(lruStore.load())
    }
    private var lastFallbackGridKey: String = GridCacheKey.sanitize(initialGridKey)

    @Volatile
    private var cachedStorageBytesSnapshot: Long = 0L

    /** Returns the last asynchronously computed WebView storage size in bytes (zero-I/O). */
    fun cachedStorageBytes(): Long = cachedStorageBytesSnapshot

    /**
     * Scans `app_webview/` off the UI thread and updates [cachedStorageBytes]. Never called
     * synchronously during startup `initialOverview()`.
     */
    fun refreshStorageSnapshot(): Long {
        val dir = runCatching { webViewDataDirProvider() }.getOrNull()
        val measured = if (dir != null && dir.exists()) computeDirectoryBytes(dir) else 0L
        cachedStorageBytesSnapshot = measured
        return measured
    }

    /** Returns an immutable snapshot of persisted per-profile last-used timestamps (for diagnostics/tests). */
    internal fun profileLastUsedSnapshot(): Map<String, Long> = synchronized(lock) {
        LinkedHashMap(profileLastUsedMs)
    }

    /**
     * Binds [webView] to [gridCacheKey]'s isolated profile BEFORE `loadUrl` is called and tracks
     * the reference for safe profile lifecycle management. Must be invoked on the main thread
     * (such as inside Compose `AndroidView.factory`).
     *
     * Returns the deterministic profile name (`grid_<key>`) for the grid.
     */
    fun attachWebView(webView: WebView, gridCacheKey: String): String {
        val sanitizedKey = GridCacheKey.sanitize(gridCacheKey)
        val profileName = profileNameForGridKey(sanitizedKey)
        if (backend.isMultiProfileSupported()) {
            synchronized(lock) {
                val _ = pendingDeleteProfiles.remove(profileName)
                val refs = activeWebViewsByProfile.getOrPut(profileName) { mutableListOf() }
                pruneDeadRefsLocked(refs)
                if (refs.none { it.get() === webView }) {
                    val _ = refs.add(WeakReference(webView))
                }
                touchProfileLocked(profileName)
            }
            backend.setProfile(webView, profileName)
            enforceProfileCapOnMainThread(protectedProfileName = profileName)
        } else {
            val shouldPurgeDefault = synchronized(lock) {
                val changed = lastFallbackGridKey != sanitizedKey
                lastFallbackGridKey = sanitizedKey
                val refs = activeWebViewsByProfile.getOrPut(FALLBACK_TRACKING_KEY) { mutableListOf() }
                pruneDeadRefsLocked(refs)
                if (refs.none { it.get() === webView }) {
                    val _ = refs.add(WeakReference(webView))
                }
                changed
            }
            if (shouldPurgeDefault) {
                clearDefaultStorageOnMainThread()
            }
        }
        return profileName
    }

    /**
     * Unregisters [webView] after it has been destroyed/disposed. If its profile was scheduled for
     * deferred deletion and no other active WebViews remain attached to that profile, deletes the
     * profile immediately on the main thread.
     */
    fun detachWebView(webView: WebView, gridCacheKey: String) {
        val profileName = profileNameForGridKey(gridCacheKey)
        mainThreadExecutor(
            Runnable {
                val profileToDelete = synchronized(lock) {
                    val key = if (activeWebViewsByProfile.containsKey(profileName)) {
                        profileName
                    } else {
                        FALLBACK_TRACKING_KEY
                    }
                    val refs = activeWebViewsByProfile[key]
                    if (refs != null) {
                        val _ = refs.removeAll { it.get() == null || it.get() === webView }
                        if (refs.isEmpty()) {
                            val _ = activeWebViewsByProfile.remove(key)
                        }
                    }
                    if (key == profileName && !activeWebViewsByProfile.containsKey(profileName) && pendingDeleteProfiles.remove(profileName)) {
                        removeProfileTimestampLocked(profileName)
                        profileName
                    } else {
                        null
                    }
                }
                if (profileToDelete != null && backend.isMultiProfileSupported()) {
                    val _ = backend.deleteProfile(profileToDelete)
                }
            },
        )
    }

    /**
     * Called when the active grid switches to [targetGridKey].
     *
     * When multi-profile is supported, updates LRU order and enforces [maxProfiles] by evicting
     * oldest inactive `grid_*` profiles (deferring any with live attached WebViews).
     * When multi-profile is unsupported, purges default WebView storage on grid boundaries.
     */
    fun onGridSwitched(targetGridKey: String) {
        val sanitizedKey = GridCacheKey.sanitize(targetGridKey)
        val targetProfile = profileNameForGridKey(sanitizedKey)
        mainThreadExecutor(
            Runnable {
                if (backend.isMultiProfileSupported()) {
                    synchronized(lock) {
                        lastFallbackGridKey = sanitizedKey
                        touchProfileLocked(targetProfile)
                    }
                    enforceProfileCapOnMainThread(protectedProfileName = targetProfile)
                    return@Runnable
                }
                val shouldPurge = synchronized(lock) {
                    val changed = lastFallbackGridKey != sanitizedKey
                    lastFallbackGridKey = sanitizedKey
                    changed
                }
                if (shouldPurge) {
                    clearDefaultStorageOnMainThread()
                }
            },
        )
    }

    /**
     * Clears cookies, DOM storage, and HTTP cache for ONLY [gridKey]'s profile, leaving all other
     * grid profiles intact. When [WebViewFeature.MULTI_PROFILE] is unsupported, clears the shared
     * default storage only if [gridKey] matches the active fallback grid so clearing an inactive
     * grid never wipes the active grid's WebView session.
     */
    fun clearGridStorage(gridKey: String) {
        val sanitizedKey = GridCacheKey.sanitize(gridKey)
        val profileName = profileNameForGridKey(sanitizedKey)
        mainThreadExecutor(
            Runnable {
                if (!backend.isMultiProfileSupported()) {
                    val isActiveFallbackGrid = synchronized(lock) {
                        lastFallbackGridKey == sanitizedKey
                    }
                    if (isActiveFallbackGrid) {
                        clearDefaultStorageOnMainThread()
                    }
                    return@Runnable
                }
                val activeViews = snapshotActiveViews(profileName)
                backend.clearProfileData(profileName)
                for (wv in activeViews) {
                    backend.clearWebViewHttpCache(wv)
                }
                if (activeViews.isEmpty()) {
                    synchronized(lock) {
                        val _ = pendingDeleteProfiles.remove(profileName)
                        removeProfileTimestampLocked(profileName)
                    }
                    val _ = backend.deleteProfile(profileName)
                }
            },
        )
    }

    /**
     * Deletes all `grid_*` WebView profiles (deferring any with an active WebView until disposal)
     * and wipes legacy default profile cookies, DOM storage, and HTTP cache.
     */
    fun clearAllGridsStorage() {
        mainThreadExecutor(
            Runnable {
                if (!backend.isMultiProfileSupported()) {
                    clearDefaultStorageOnMainThread()
                    return@Runnable
                }
                val gridProfiles = LinkedHashSet<String>()
                for (name in backend.getAllProfileNames()) {
                    if (isGridProfileName(name)) {
                        val _ = gridProfiles.add(name)
                    }
                }
                synchronized(lock) {
                    for (name in activeWebViewsByProfile.keys) {
                        if (isGridProfileName(name)) {
                            val _ = gridProfiles.add(name)
                        }
                    }
                    for (name in profileLastUsedMs.keys) {
                        if (isGridProfileName(name)) {
                            val _ = gridProfiles.add(name)
                        }
                    }
                }
                for (profileName in gridProfiles) {
                    purgeAndDeleteOrDeferProfileOnMainThread(profileName)
                }
                clearDefaultStorageOnMainThread()
                cachedStorageBytesSnapshot = 0L
            },
        )
    }

    /**
     * Purges and deletes the WebView profile for a removed grid [gridKey]. If an active WebView is
     * currently bound to that profile, clears its cookies/storage/cache immediately and defers
     * `ProfileStore.deleteProfile` until disposal.
     */
    fun deleteGridStorage(gridKey: String) {
        val profileName = profileNameForGridKey(gridKey)
        mainThreadExecutor(
            Runnable {
                if (!backend.isMultiProfileSupported()) {
                    clearDefaultStorageOnMainThread()
                    return@Runnable
                }
                purgeAndDeleteOrDeferProfileOnMainThread(profileName)
            },
        )
    }

    /**
     * Reclaims oldest inactive `grid_*` WebView profiles during low-disk or high-water sweeps.
     * Runs all [ProfileStore]/[CookieManager]/[WebStorage] calls on the Android main thread and
     * never blocks while holding [lock] or `AssetCacheManager.lock`.
     */
    fun reclaimInactiveProfiles(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val beforeBytes = cachedStorageBytesSnapshot
        var removedCount = 0
        val latch = CountDownLatch(1)
        mainThreadExecutor(
            Runnable {
                try {
                    if (!backend.isMultiProfileSupported()) {
                        return@Runnable
                    }
                    val activeProfile = synchronized(lock) { profileNameForGridKey(lastFallbackGridKey) }
                    val existingGridProfiles = backend.getAllProfileNames().filter(::isGridProfileName)
                    val timestamps = synchronized(lock) { LinkedHashMap(profileLastUsedMs) }
                    val candidates = existingGridProfiles
                        .filter { it != activeProfile }
                        .sortedWith(compareBy<String>({ timestamps[it] ?: 0L }, { it }))
                    for (victim in candidates) {
                        if (snapshotActiveViews(victim).isNotEmpty()) {
                            // Never delete a profile with an attached WebView; defer deletion instead.
                            purgeAndDeleteOrDeferProfileOnMainThread(victim)
                            continue
                        }
                        purgeAndDeleteOrDeferProfileOnMainThread(victim)
                        removedCount++
                    }
                } finally {
                    latch.countDown()
                }
            },
        )
        // Bounded wait off any lock so background sweeps observe the reclaimed count without deadlocking.
        val _ = runCatching { latch.await(RECLAIM_MAIN_THREAD_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        if (removedCount <= 0) return PurgeResult()
        val afterBytes = if (webViewDataDirProvider() != null) {
            refreshStorageSnapshot()
        } else {
            val estimatedReduction = minOf(beforeBytes, removedCount.toLong() * ESTIMATED_BYTES_PER_PROFILE)
            val updated = (beforeBytes - estimatedReduction).coerceAtLeast(0L)
            cachedStorageBytesSnapshot = updated
            updated
        }
        val measuredFreed = (beforeBytes - afterBytes).coerceAtLeast(0L)
        val reportedFreed = if (measuredFreed > 0L) {
            measuredFreed
        } else {
            minOf(bytesToFree, removedCount.toLong() * ESTIMATED_BYTES_PER_PROFILE)
        }
        return PurgeResult(filesRemoved = removedCount, bytesFreed = reportedFreed)
    }

    internal fun setCachedStorageBytesForTest(bytes: Long) {
        cachedStorageBytesSnapshot = bytes.coerceAtLeast(0L)
    }

    internal fun activeWebViewCount(gridKey: String): Int {
        val profileName = profileNameForGridKey(gridKey)
        return synchronized(lock) {
            val refs = activeWebViewsByProfile[profileName] ?: return@synchronized 0
            pruneDeadRefsLocked(refs)
            if (refs.isEmpty()) {
                val _ = activeWebViewsByProfile.remove(profileName)
            }
            refs.size
        }
    }

    internal fun isProfilePendingDeletion(gridKey: String): Boolean {
        val profileName = profileNameForGridKey(gridKey)
        return synchronized(lock) { profileName in pendingDeleteProfiles }
    }

    private fun enforceProfileCapOnMainThread(protectedProfileName: String) {
        val cap = maxProfiles
        if (cap <= 0 || !backend.isMultiProfileSupported()) return
        val existingGridProfiles = LinkedHashSet<String>()
        for (name in backend.getAllProfileNames()) {
            if (isGridProfileName(name)) {
                val _ = existingGridProfiles.add(name)
            }
        }
        val (activeProfile, timestamps) = synchronized(lock) {
            val staleKeys = profileLastUsedMs.keys.filter { key ->
                key != protectedProfileName &&
                    key !in existingGridProfiles &&
                    !activeWebViewsByProfile.containsKey(key)
            }
            if (staleKeys.isNotEmpty()) {
                for (key in staleKeys) {
                    val _ = profileLastUsedMs.remove(key)
                }
                lruStore.save(LinkedHashMap(profileLastUsedMs))
            }
            profileNameForGridKey(lastFallbackGridKey) to LinkedHashMap(profileLastUsedMs)
        }
        if (existingGridProfiles.size <= cap) return
        val protectedSet = setOf(protectedProfileName, activeProfile)
        val candidates = existingGridProfiles
            .filter { it !in protectedSet }
            .sortedWith(compareBy<String>({ timestamps[it] ?: 0L }, { it }))
        var remaining = existingGridProfiles.size
        for (victim in candidates) {
            if (remaining <= cap) break
            purgeAndDeleteOrDeferProfileOnMainThread(victim)
            remaining--
        }
    }

    private fun purgeAndDeleteOrDeferProfileOnMainThread(profileName: String) {
        val activeViews = snapshotActiveViews(profileName)
        backend.clearProfileData(profileName)
        for (wv in activeViews) {
            backend.clearWebViewHttpCache(wv)
        }
        if (activeViews.isEmpty()) {
            synchronized(lock) {
                val _ = pendingDeleteProfiles.remove(profileName)
                removeProfileTimestampLocked(profileName)
            }
            val _ = backend.deleteProfile(profileName)
        } else {
            synchronized(lock) {
                val _ = pendingDeleteProfiles.add(profileName)
            }
        }
    }

    private fun touchProfileLocked(profileName: String) {
        if (!isGridProfileName(profileName)) return
        profileLastUsedMs[profileName] = clockMs()
        lruStore.save(LinkedHashMap(profileLastUsedMs))
    }

    private fun removeProfileTimestampLocked(profileName: String) {
        if (profileLastUsedMs.remove(profileName) != null) {
            lruStore.save(LinkedHashMap(profileLastUsedMs))
        }
    }

    private fun clearDefaultStorageOnMainThread() {
        backend.clearDefaultProfileData()
        val fallbackViews = snapshotActiveViews(FALLBACK_TRACKING_KEY)
        for (wv in fallbackViews) {
            backend.clearWebViewHttpCache(wv)
        }
    }

    private fun snapshotActiveViews(profileKey: String): List<WebView> = synchronized(lock) {
        val refs = activeWebViewsByProfile[profileKey] ?: return@synchronized emptyList()
        pruneDeadRefsLocked(refs)
        if (refs.isEmpty()) {
            val _ = activeWebViewsByProfile.remove(profileKey)
            emptyList()
        } else {
            refs.mapNotNull { it.get() }
        }
    }

    private fun pruneDeadRefsLocked(refs: MutableList<WeakReference<WebView>>) {
        val _ = refs.removeAll { it.get() == null }
    }

    companion object {
        const val PROFILE_PREFIX: String = "grid_"
        private const val FALLBACK_TRACKING_KEY: String = "__default__"
        private const val WEBVIEW_DATA_DIR_NAME: String = "app_webview"
        private const val RECLAIM_MAIN_THREAD_TIMEOUT_MS: Long = 2_000L
        private const val ESTIMATED_BYTES_PER_PROFILE: Long = 16L * 1024L * 1024L

        internal fun computeDirectoryBytes(root: File): Long {
            if (!root.exists()) return 0L
            if (root.isFile) return root.length().coerceAtLeast(0L)
            var total = 0L
            val stack = ArrayDeque<File>()
            stack.addLast(root)
            while (stack.isNotEmpty()) {
                val current = stack.removeLast()
                val children = current.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        stack.addLast(child)
                    } else {
                        total += child.length().coerceAtLeast(0L)
                    }
                }
            }
            return total
        }

        /** Deterministic profile name derived from a sanitized [GridCacheKey]. */
        fun profileNameForGridKey(gridKey: String): String = "$PROFILE_PREFIX${GridCacheKey.sanitize(gridKey)}"

        /** Deterministic profile name derived from a [Grid]. */
        fun profileNameForGrid(grid: Grid): String = profileNameForGridKey(GridCacheKey.fromGrid(grid))

        /** Returns true if [profileName] is a Linkpoint per-grid WebView profile. */
        fun isGridProfileName(profileName: String): Boolean = profileName.startsWith(PROFILE_PREFIX) && profileName.length > PROFILE_PREFIX.length

        private fun runOnAndroidMainThread(block: Runnable) {
            val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
            if (mainLooper == null || Looper.myLooper() === mainLooper) {
                block.run()
            } else {
                val _ = Handler(mainLooper).post(block)
            }
        }
    }
}

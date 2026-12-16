package app.linkpoint.viewer.data

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import java.lang.ref.WeakReference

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
) {
    constructor(initialGridKey: String = GridCacheKey.DEFAULT) : this(
        initialGridKey = initialGridKey,
        backend = AndroidXWebViewProfileBackend,
        mainThreadExecutor = ::runOnAndroidMainThread,
    )

    private val lock = Any()
    private val activeWebViewsByProfile = LinkedHashMap<String, MutableList<WeakReference<WebView>>>()
    private val pendingDeleteProfiles = LinkedHashSet<String>()
    private var lastFallbackGridKey: String = GridCacheKey.sanitize(initialGridKey)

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
            }
            backend.setProfile(webView, profileName)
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
     * When multi-profile is supported, each grid keeps its own profile intact across switches.
     * When multi-profile is unsupported, purges default WebView storage on grid boundaries.
     */
    fun onGridSwitched(targetGridKey: String) {
        val sanitizedKey = GridCacheKey.sanitize(targetGridKey)
        mainThreadExecutor(
            Runnable {
                if (backend.isMultiProfileSupported()) {
                    synchronized(lock) {
                        lastFallbackGridKey = sanitizedKey
                    }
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
                }
                for (profileName in gridProfiles) {
                    purgeAndDeleteOrDeferProfileOnMainThread(profileName)
                }
                clearDefaultStorageOnMainThread()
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

    private fun purgeAndDeleteOrDeferProfileOnMainThread(profileName: String) {
        val activeViews = snapshotActiveViews(profileName)
        backend.clearProfileData(profileName)
        for (wv in activeViews) {
            backend.clearWebViewHttpCache(wv)
        }
        if (activeViews.isEmpty()) {
            synchronized(lock) {
                val _ = pendingDeleteProfiles.remove(profileName)
            }
            val _ = backend.deleteProfile(profileName)
        } else {
            synchronized(lock) {
                val _ = pendingDeleteProfiles.add(profileName)
            }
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

package app.linkpoint.viewer.data

import android.webkit.WebView
import app.linkpoint.core.TestSignal
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Shared Robolectric fake [WebViewProfileBackend] for testing grid-scoped WebView profile
 * isolation across `:viewer-data`, `:viewer-host`, feature modules, and `:app`.
 */
class FakeWebViewProfileBackend(
    var multiProfileSupported: Boolean = true,
) : WebViewProfileBackend {
    val profiles: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    val boundProfiles = CopyOnWriteArrayList<Pair<WebView, String>>()
    val clearedProfiles = CopyOnWriteArrayList<String>()
    val deletedProfiles = CopyOnWriteArrayList<String>()
    val clearedHttpCacheViews = CopyOnWriteArrayList<WebView>()

    @Volatile
    var defaultProfileClearCount: Int = 0
    val changed = TestSignal()

    override fun isMultiProfileSupported(): Boolean = multiProfileSupported

    override fun setProfile(webView: WebView, profileName: String) {
        val _ = profiles.add(profileName)
        val _ = boundProfiles.add(webView to profileName)
        changed.signal()
    }

    override fun getAllProfileNames(): List<String> = profiles.toList()

    override fun clearProfileData(profileName: String) {
        val _ = clearedProfiles.add(profileName)
        changed.signal()
    }

    override fun deleteProfile(profileName: String): Boolean {
        val _ = deletedProfiles.add(profileName)
        val removed = profiles.remove(profileName)
        changed.signal()
        return removed
    }

    override fun clearDefaultProfileData() {
        defaultProfileClearCount++
        changed.signal()
    }

    override fun clearWebViewHttpCache(webView: WebView) {
        val _ = clearedHttpCacheViews.add(webView)
        changed.signal()
    }
}

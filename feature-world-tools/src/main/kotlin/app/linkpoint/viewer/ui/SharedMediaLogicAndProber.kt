package app.linkpoint.viewer.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlaybackState
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlugin
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Pure, unit-testable rules for resolving per-face Shared Media (MOAP) entries, enforcing
 * `firstClickInteract`, `MediaEntry.controls` (STANDARD vs MINI), `permsInteract`, `permsControl`,
 * and mapping probed Content-Type headers into [ObjectMediaPlayback.resolvePlugin].
 */
object SharedMediaLogic {
    const val CONTROLS_STANDARD: Int = 0
    const val CONTROLS_MINI: Int = 1

    data class ResolvedMediaFace(
        val faceIndex: Int,
        val entry: MediaEntry,
        val isPickedFace: Boolean,
    )

    /** Returns every face on [obj] that carries a non-null [MediaEntry], in face-index order. */
    fun listMediaFaces(obj: SimObject): List<Pair<Int, MediaEntry>> = obj.mediaEntries.mapIndexedNotNull { index, entry ->
        entry?.let { index to it }
    }

    /**
     * Scans a linkset (root prim + child prims from [SceneStore.members]) for the first prim face
     * carrying a [MediaEntry], returning `(prim, faceIndex)` or `null` if none exists.
     */
    fun findFirstLinksetMediaFace(scene: SceneStore, rootLocalId: Long): Pair<SimObject, Int>? {
        val root = scene.get(rootLocalId) ?: return null
        for (member in scene.members(root)) {
            val firstFace = listMediaFaces(member).firstOrNull()
            if (firstFace != null) {
                return member to firstFace.first
            }
        }
        return null
    }

    /**
     * Builds a synthetic [PickHit] at the center of [faceIndex] on [mediaObj] for HUD menu
     * Shared Media activation, transforming center surface coordinates `st = (0.5, 0.5)` through
     * the face's [TextureEntry] appearance via [HudLayout.stCoords].
     */
    fun buildHudMenuMediaPickHit(mediaObj: SimObject, faceIndex: Int): PickHit {
        val centerSt = Vec3(0.5f, 0.5f, 0f)
        val centerUv = HudLayout.stCoords(
            u = centerSt.x,
            v = centerSt.y,
            app = mediaObj.textures?.face(faceIndex),
        )
        return PickHit(
            obj = mediaObj,
            distance = 0f,
            worldPoint = Vec3.ZERO,
            localPoint = Vec3.ZERO,
            faceIndex = faceIndex,
            uv = centerUv,
            isAvatar = false,
            fullId = mediaObj.fullId,
            st = centerSt,
        )
    }

    /**
     * Resolves the best Shared Media face for a picked prim: prefers [pickedFaceIndex] when that
     * face has a [MediaEntry], otherwise falls back to the first media face on [obj].
     */
    fun resolveMediaFace(obj: SimObject, pickedFaceIndex: Int): ResolvedMediaFace? {
        val pickedEntry = obj.mediaEntries.getOrNull(pickedFaceIndex)
        if (pickedEntry != null) {
            return ResolvedMediaFace(
                faceIndex = pickedFaceIndex,
                entry = pickedEntry,
                isPickedFace = true,
            )
        }
        val first = listMediaFaces(obj).firstOrNull() ?: return null
        return ResolvedMediaFace(
            faceIndex = first.first,
            entry = first.second,
            isPickedFace = false,
        )
    }

    /**
     * Resolves the best Shared Media face for an explicit `ClickAction.OPEN_MEDIA` request:
     * prefers [pickedFaceIndex] when that face carries a [MediaEntry]; otherwise prefers the first
     * face on [obj] that satisfies [canInteractMedia] for ([isOwner], [isGroupMember]), falling
     * back to the first media face in read-only mode when all faces restrict interaction.
     */
    fun resolveMediaFaceForOpenMedia(
        obj: SimObject,
        pickedFaceIndex: Int,
        isOwner: Boolean,
        isGroupMember: Boolean,
    ): ResolvedMediaFace? {
        val pickedEntry = obj.mediaEntries.getOrNull(pickedFaceIndex)
        if (pickedEntry != null) {
            return ResolvedMediaFace(
                faceIndex = pickedFaceIndex,
                entry = pickedEntry,
                isPickedFace = true,
            )
        }
        val faces = listMediaFaces(obj)
        val interactive = faces.firstOrNull { (_, entry) ->
            canInteractMedia(entry, isOwner, isGroupMember)
        }
        val chosen = interactive ?: faces.firstOrNull() ?: return null
        return ResolvedMediaFace(
            faceIndex = chosen.first,
            entry = chosen.second,
            isPickedFace = false,
        )
    }

    /** Outcome of evaluating a user tap on a prim face for Shared Media interaction. */
    sealed interface SharedMediaTapDecision {
        /** Open [SharedMediaSheet] immediately for [face]. */
        data class OpenSheet(val face: ResolvedMediaFace) : SharedMediaTapDecision

        /** Focus the unfocused `firstClickInteract = false` media face and consume the tap. */
        data class FocusFace(val faceIndex: Int, val entry: MediaEntry) : SharedMediaTapDecision

        /** Do not handle as Shared Media; clear media focus and fall through to normal click/touch. */
        data object Fallthrough : SharedMediaTapDecision
    }

    /**
     * Evaluates whether a Quick-Touch tap on [pickedFaceIndex] should open the Shared Media sheet
     * directly via [ObjectMediaPlayback.firstClickShouldInteract]. Only applies when the tapped
     * face itself carries a [MediaEntry] and [settingAllows] is true.
     */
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

    /**
     * Evaluates whether a tap on [pickedFaceIndex] should focus an unfocused
     * `firstClickInteract = false` Shared Media face (first tap of the Second Life two-tap flow)
     * instead of opening the sheet or falling through to LSL touch.
     */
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

    /**
     * Evaluates a two-tap Shared Media interaction on [pickedFaceIndex]:
     * - When [mediaEnabled] is false, always returns [SharedMediaTapDecision.Fallthrough].
     * - When [ObjectMediaPlayback.permitsInteract] denies the actor relation ([isOwner],
     *   [isGroupMember]), returns [SharedMediaTapDecision.Fallthrough].
     * - When the face qualifies for immediate interaction (either `firstClickInteract = true` or
     *   already focused), returns [SharedMediaTapDecision.OpenSheet].
     * - When [mediaEnabled] is true and the face has an unfocused `firstClickInteract = false`
     *   [MediaEntry], returns [SharedMediaTapDecision.FocusFace].
     * - When the face has no [MediaEntry], returns [SharedMediaTapDecision.Fallthrough].
     */
    fun evaluateMediaTap(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        mediaEnabled: Boolean,
        isOwner: Boolean = false,
        isGroupMember: Boolean = false,
    ): SharedMediaTapDecision = when (
        val decision = ObjectMediaPlayback.evaluateMediaTap(
            obj = obj,
            pickedFaceIndex = pickedFaceIndex,
            mediaImpl = mediaImpl,
            mediaEnabled = mediaEnabled,
            isOwner = isOwner,
            isGroupMember = isGroupMember,
        )
    ) {
        is ObjectMediaPlayback.MediaTapDecision.OpenSheet -> SharedMediaTapDecision.OpenSheet(
            ResolvedMediaFace(
                faceIndex = decision.face.faceIndex,
                entry = decision.face.entry,
                isPickedFace = decision.face.isPickedFace,
            ),
        )

        is ObjectMediaPlayback.MediaTapDecision.FocusFace -> SharedMediaTapDecision.FocusFace(
            faceIndex = decision.faceIndex,
            entry = decision.entry,
        )

        ObjectMediaPlayback.MediaTapDecision.Fallthrough -> SharedMediaTapDecision.Fallthrough
    }

    /** True when the actor satisfies [MediaEntry.permsInteract] for this media face. */
    fun canInteractMedia(entry: MediaEntry, isOwner: Boolean, isGroupMember: Boolean): Boolean = ObjectMediaPlayback.permitsInteract(entry.permsInteract, isOwner, isGroupMember)

    /** True when the actor satisfies [MediaEntry.permsControl] for this media face. */
    fun canControlMedia(entry: MediaEntry, isOwner: Boolean, isGroupMember: Boolean): Boolean = ObjectMediaPlayback.permitsInteract(entry.permsControl, isOwner, isGroupMember)

    /**
     * True when URL editing and navigation controls (Back, Forward, Home, Reload) should be
     * interactive: requires `controls == CONTROLS_STANDARD`, [canControlMedia], AND
     * [canInteractMedia].
     */
    fun canEditUrlOrNavigate(entry: MediaEntry, isOwner: Boolean, isGroupMember: Boolean): Boolean = entry.controls == CONTROLS_STANDARD &&
        canControlMedia(entry, isOwner, isGroupMember) &&
        canInteractMedia(entry, isOwner, isGroupMember)

    /** Active URL to display/load: live impl URL when present, else [ObjectMediaPlayback.effectiveUrl]. */
    fun activeUrlFor(entry: MediaEntry, mediaImpl: MediaImplState?): String = mediaImpl?.currentUrl?.takeIf { it.isNotBlank() } ?: ObjectMediaPlayback.effectiveUrl(entry)

    /**
     * Normalizes user-typed URLs: trims whitespace and prepends `https://` when no scheme is
     * specified. Rejects blank input by returning `""`.
     */
    fun normalizeUserUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains("://") || trimmed.startsWith("about:", ignoreCase = true) || trimmed.startsWith("data:", ignoreCase = true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    /** True when [url] is the literal `about:blank` document. */
    fun isAboutBlank(url: String): Boolean = url.trim().equals("about:blank", ignoreCase = true)

    /** True when [url] uses an `http://` or `https://` scheme suitable for OkHttp HEAD probing or external browser launch. */
    fun isHttpOrHttps(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
    }

    /**
     * True when [url] may be launched in an external browser: the active probe must not have
     * blocked the target, and [url] must satisfy [ParcelMediaHttpGuard.isAllowedParcelMediaUrl]
     * (credential-free, public host literal, and no cleartext `http://` to any HTTPS-only domain).
     */
    fun canOpenExternalUrl(
        url: String,
        isBlockedByGuard: Boolean,
        domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    ): Boolean {
        if (isBlockedByGuard) return false
        val trimmed = url.trim()
        val ssrfAllowed = isHttpOrHttps(trimmed) &&
            ParcelMediaHttpGuard.isAllowedParcelMediaUrl(trimmed)
        if (!ssrfAllowed) return false
        val filterEval = domainFilterCheck?.invoke(trimmed)
        return filterEval == null || filterEval == MediaDomainEvaluation.ALLOWED
    }

    /**
     * Normalizes a probed `Content-Type` header so HLS playlists (`application/vnd.apple.mpegurl`,
     * `application/x-mpegurl`) map cleanly into [ObjectMediaPlayback.resolvePlugin] as video.
     */
    fun normalizeContentTypeForPlugin(rawContentType: String?): String? {
        if (rawContentType.isNullOrBlank()) return null
        val mime = rawContentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        return when (mime) {
            "application/vnd.apple.mpegurl",
            "application/x-mpegurl",
            -> "video/x-mpegurl"

            "application/xhtml+xml" -> "text/html"

            else -> rawContentType
        }
    }

    /**
     * Fallback MIME hint used only when an HTTP/HTTPS HEAD probe fails or returns an unknown
     * content type (e.g. servers that reject HEAD with 405).
     */
    fun fallbackContentTypeForUrl(url: String): String? {
        if (!isHttpOrHttps(url)) return null
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return when {
            path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m3u8") ||
                path.endsWith(".mov") || path.endsWith(".mkv") || path.endsWith(".m4v") -> "video/mp4"

            path.endsWith(".mp3") || path.endsWith(".ogg") || path.endsWith(".aac") ||
                path.endsWith(".flac") || path.endsWith(".wav") || path.endsWith(".m4a") -> "audio/mpeg"

            else -> "text/html"
        }
    }

    /**
     * Resolves the plugin for [url] given an optional probed [rawContentType], delegating to
     * [ObjectMediaPlayback.resolvePlugin] and falling back cleanly when HEAD probing yields
     * [MediaPlugin.UNKNOWN] for an HTTP/HTTPS URL.
     */
    fun resolvePluginWithFallback(url: String, rawContentType: String?): Pair<MediaPlugin, String?> {
        val normalized = normalizeContentTypeForPlugin(rawContentType)
        val direct = ObjectMediaPlayback.resolvePlugin(url, normalized)
        if (direct != MediaPlugin.UNKNOWN) return direct to normalized
        val fallbackMime = fallbackContentTypeForUrl(url) ?: return MediaPlugin.UNKNOWN to normalized
        return ObjectMediaPlayback.resolvePlugin(url, fallbackMime) to fallbackMime
    }

    /** Human-readable playback state label for `ObjectDetailsSummary` and media badges. */
    fun formatPlaybackState(state: MediaPlaybackState?): String = when (state) {
        MediaPlaybackState.LOADING -> "Loading"
        MediaPlaybackState.PLAYING -> "Playing"
        MediaPlaybackState.PAUSED -> "Paused"
        MediaPlaybackState.STOPPED -> "Stopped"
        MediaPlaybackState.IDLE, null -> "Idle"
    }

    /** Localized playback state label resource; English defaults match [formatPlaybackState]. */
    @StringRes
    fun playbackStateLabelRes(state: MediaPlaybackState?): Int = when (state) {
        MediaPlaybackState.LOADING -> FeatureWorldToolsR.string.world_shared_media_state_loading
        MediaPlaybackState.PLAYING -> FeatureWorldToolsR.string.world_shared_media_state_playing
        MediaPlaybackState.PAUSED -> FeatureWorldToolsR.string.world_shared_media_state_paused
        MediaPlaybackState.STOPPED -> FeatureWorldToolsR.string.world_shared_media_state_stopped
        MediaPlaybackState.IDLE, null -> FeatureWorldToolsR.string.world_shared_media_state_idle
    }

    /** Formats a millisecond playback position as `MM:SS` (or `H:MM:SS` when >= 1 hour). */
    fun formatMediaTimestamp(positionMs: Long): String = LocaleFormatters.formatMediaDuration(positionMs)

    /** Display URL stripped of scheme prefix for compact address bar readouts. */
    fun formatDisplayUrl(url: String): String = url.removePrefix("https://").removePrefix("http://").ifBlank { "—" }

    /** True if [url] uses an allowed WebView navigation scheme (`http://`, `https://`, or `about:blank`). */
    fun isAllowedWebViewScheme(url: String): Boolean {
        val trimmed = url.trim()
        return isHttpOrHttps(trimmed) || isAboutBlank(trimmed)
    }

    /**
     * Returns whether WebView media playback must require a user gesture. When Android System
     * WebView does not support [WebViewFeature.MUTE_AUDIO], autoplay is gated behind a user
     * gesture to satisfy WCAG 2.2 SC 1.4.2 (Technique G171).
     */
    fun mediaPlaybackRequiresUserGesture(supportsNativeMute: Boolean): Boolean = !supportsNativeMute

    /**
     * Guarded JavaScript fallback that mutes or unmutes same-origin `<audio>` and `<video>`
     * elements when [WebViewFeature.MUTE_AUDIO] is unavailable (WCAG 2.2 SC 1.4.2, Technique G170).
     */
    fun buildWebViewMuteFallbackScript(muted: Boolean): String = "(function(){try{document.querySelectorAll('audio,video').forEach(function(el){el.muted=$muted;});}catch(e){}})();"
}

/**
 * SSRF guard for Shared Media (MOAP) WebView loads, navigations, bounce-backs, and subresource
 * requests. Enforces `http://`/`https://` schemes, [ParcelMediaHttpGuard.isAllowedParcelMediaUrl],
 * and [ParcelMediaHttpGuard.PublicOnlyDns] resolution so private, loopback, link-local, CGNAT, ULA,
 * multicast, and cleartext HTTPS-only domain targets cannot be reached from untrusted prim media.
 */
object SharedMediaWebViewGuard {
    val defaultPublicOnlyDns: Dns = ParcelMediaHttpGuard.PublicOnlyDns()

    /**
     * Fast, non-blocking syntactic check for main-thread navigation / load guards: allows
     * `about:blank` or HTTP(S) URLs that pass [ParcelMediaHttpGuard.isAllowedParcelMediaUrl].
     */
    fun isSyntacticallyAllowedNavigationUrl(
        url: String,
        domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    ): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        if (SharedMediaLogic.isAboutBlank(trimmed)) return true
        val ssrfAllowed = SharedMediaLogic.isHttpOrHttps(trimmed) &&
            ParcelMediaHttpGuard.isAllowedParcelMediaUrl(trimmed)
        if (!ssrfAllowed) return false
        val filterEval = domainFilterCheck?.invoke(trimmed)
        return filterEval == null || filterEval == MediaDomainEvaluation.ALLOWED
    }

    /**
     * Returns true when a top-level navigation from [currentUrl] to [candidateUrl] would
     * downgrade a secure `https://` page to cleartext `http://`. Upgrades (`http://` -> `https://`),
     * same-scheme navigations, and `about:blank` are permitted.
     */
    fun isHttpsToHttpDowngrade(currentUrl: String?, candidateUrl: String): Boolean {
        val current = currentUrl?.trim().orEmpty()
        val candidate = candidateUrl.trim()
        return current.startsWith("https://", ignoreCase = true) &&
            candidate.startsWith("http://", ignoreCase = true)
    }

    /**
     * Full SSRF check for HTTP(S) URLs: validates scheme,
     * [ParcelMediaHttpGuard.isAllowedParcelMediaUrl], and DNS resolution via
     * [ParcelMediaHttpGuard.PublicOnlyDns]. Must be called off the UI thread.
     */
    fun isAllowedPublicHttpUrl(
        url: String,
        dns: Dns = defaultPublicOnlyDns,
        domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    ): Boolean {
        val trimmed = url.trim()
        if (!SharedMediaLogic.isHttpOrHttps(trimmed)) return false
        if (!ParcelMediaHttpGuard.isAllowedParcelMediaUrl(trimmed)) return false
        val filterEval = domainFilterCheck?.invoke(trimmed)
        if (filterEval != null && filterEval != MediaDomainEvaluation.ALLOWED) return false
        val host = trimmed.toHttpUrlOrNull()?.host?.takeIf { it.isNotBlank() } ?: return false
        return try {
            dns.lookup(host).isNotEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Validates a `WebViewClient.shouldInterceptRequest` URL (main-frame or subresource).
     * Rejects any non-`http`/`https` scheme (including `data:` and `file:`) and any host whose
     * resolved addresses fail [ParcelMediaHttpGuard.PublicOnlyDns].
     */
    fun isAllowedInterceptRequestUrl(
        url: String?,
        dns: Dns = defaultPublicOnlyDns,
        domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    ): Boolean {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        return isAllowedPublicHttpUrl(trimmed, dns, domainFilterCheck)
    }

    /** Empty HTTP 403 response returned by `shouldInterceptRequest` for blocked targets. */
    fun blockedWebResourceResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Forbidden",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )
}

/**
 * Lightweight OkHttp `HEAD` prober for Shared Media HTTP/HTTPS URLs. Reuses [ParcelMediaHttpGuard]
 * so private/loopback SSRF targets and non-HTTP(S) schemes (`data:`, `file:`) are blocked before probing.
 */
object SharedMediaProber {
    const val USER_AGENT = "Linkpoint-Android/2.0 (SecondLife; ExoPlayer/Media3)"

    private val client: OkHttpClient by lazy {
        ParcelMediaHttpGuard.newMediaOkHttpClientBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    data class ProbeResult(
        val contentType: String?,
        val plugin: MediaPlugin,
        val blockedByGuard: Boolean = false,
        val blockedByDomainFilter: Boolean = false,
        val pendingDomainPrompt: Boolean = false,
    )

    suspend fun probe(
        url: String,
        dns: Dns = SharedMediaWebViewGuard.defaultPublicOnlyDns,
        httpClient: OkHttpClient = client,
        domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    ): ProbeResult {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            return ProbeResult(contentType = null, plugin = MediaPlugin.UNKNOWN)
        }
        if (SharedMediaLogic.isAboutBlank(trimmed)) {
            return ProbeResult(contentType = null, plugin = MediaPlugin.WEB)
        }
        if (!SharedMediaLogic.isHttpOrHttps(trimmed) ||
            !ParcelMediaHttpGuard.isAllowedParcelMediaUrl(trimmed)
        ) {
            return ProbeResult(contentType = null, plugin = MediaPlugin.UNKNOWN, blockedByGuard = true)
        }
        when (domainFilterCheck?.invoke(trimmed)) {
            MediaDomainEvaluation.INVALID_HOST -> {
                return ProbeResult(contentType = null, plugin = MediaPlugin.UNKNOWN, blockedByGuard = true)
            }

            MediaDomainEvaluation.BLOCKED -> {
                return ProbeResult(
                    contentType = null,
                    plugin = MediaPlugin.UNKNOWN,
                    blockedByGuard = true,
                    blockedByDomainFilter = true,
                )
            }

            MediaDomainEvaluation.PROMPT_REQUIRED -> {
                return ProbeResult(
                    contentType = null,
                    plugin = MediaPlugin.UNKNOWN,
                    blockedByGuard = true,
                    pendingDomainPrompt = true,
                )
            }

            MediaDomainEvaluation.ALLOWED, null -> Unit
        }
        return withContext(Dispatchers.IO) {
            if (!SharedMediaWebViewGuard.isAllowedPublicHttpUrl(trimmed, dns, domainFilterCheck)) {
                return@withContext ProbeResult(contentType = null, plugin = MediaPlugin.UNKNOWN, blockedByGuard = true)
            }
            val effectiveClient = if (domainFilterCheck != null) {
                httpClient.newBuilder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .build()
            } else {
                httpClient
            }
            var currentUrl = trimmed
            var rawContentType: String? = null
            var blocked = false
            var domainBlocked = false
            var domainPromptPending = false
            var hops = 0
            try {
                while (hops <= 5) {
                    val req = Request.Builder()
                        .url(currentUrl)
                        .head()
                        .header("User-Agent", USER_AGENT)
                        .build()
                    var nextRedirectUrl: String? = null
                    effectiveClient.newCall(req).execute().use { resp ->
                        if (resp.isRedirect && domainFilterCheck != null) {
                            val location = resp.header("Location")
                            val resolved = location?.let { resp.request.url.resolve(it) }?.toString()
                            if (resolved == null ||
                                !ParcelMediaHttpGuard.isAllowedParcelMediaRedirect(resp.request.url.scheme, resolved)
                            ) {
                                blocked = true
                            } else {
                                when (domainFilterCheck(resolved)) {
                                    MediaDomainEvaluation.ALLOWED -> nextRedirectUrl = resolved

                                    MediaDomainEvaluation.BLOCKED -> {
                                        blocked = true
                                        domainBlocked = true
                                    }

                                    MediaDomainEvaluation.PROMPT_REQUIRED -> {
                                        blocked = true
                                        domainPromptPending = true
                                    }

                                    MediaDomainEvaluation.INVALID_HOST -> blocked = true
                                }
                            }
                        } else if (resp.isSuccessful || resp.code in 300..399) {
                            rawContentType = resp.header("Content-Type")
                        }
                    }
                    if (blocked || nextRedirectUrl == null) break
                    currentUrl = nextRedirectUrl
                    hops++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: app.linkpoint.viewer.net.BlockedMediaTargetException) {
                blocked = true
            } catch (_: UnknownHostException) {
                blocked = true
            } catch (_: Exception) {
                // Fall back to extension/web heuristic when HEAD is rejected or unreachable.
            }
            if (blocked) {
                ProbeResult(
                    contentType = null,
                    plugin = MediaPlugin.UNKNOWN,
                    blockedByGuard = true,
                    blockedByDomainFilter = domainBlocked,
                    pendingDomainPrompt = domainPromptPending,
                )
            } else {
                val (plugin, effectiveMime) = SharedMediaLogic.resolvePluginWithFallback(currentUrl, rawContentType)
                ProbeResult(contentType = effectiveMime, plugin = plugin)
            }
        }
    }
}

fun isWebViewMuteAudioSupported(): Boolean = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO) }.getOrDefault(false)

fun applySharedMediaWebViewMute(
    webView: WebView,
    muted: Boolean,
    supportsNativeMute: Boolean = isWebViewMuteAudioSupported(),
) {
    val nativeMuted =
        supportsNativeMute &&
            runCatching {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) {
                    WebViewCompat.setAudioMuted(webView, muted)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
    if (!nativeMuted) {
        val _ = runCatching {
            webView.evaluateJavascript(SharedMediaLogic.buildWebViewMuteFallbackScript(muted), null)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
fun configureSharedMediaWebView(webView: WebView) {
    webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        setGeolocationEnabled(false)
        safeBrowsingEnabled = true
        loadWithOverviewMode = true
        useWideViewPort = true
        mediaPlaybackRequiresUserGesture = SharedMediaLogic.mediaPlaybackRequiresUserGesture(
            supportsNativeMute = isWebViewMuteAudioSupported(),
        )
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    }
}

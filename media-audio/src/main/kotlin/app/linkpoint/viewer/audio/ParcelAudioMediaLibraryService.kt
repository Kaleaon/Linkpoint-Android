package app.linkpoint.viewer.audio

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.PendingIntent
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamLibraryCodec
import app.linkpoint.viewer.data.StreamLibrarySnapshot
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.data.customMusicUrl
import app.linkpoint.viewer.mediaaudio.CommuteBriefingBridgeState
import app.linkpoint.viewer.mediaaudio.CommuteBriefingHostController
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/** Localized labels for [ParcelAudioBrowseTree] so pure JVM tests stay deterministic without Context. */
data class ParcelAudioBrowseLabels(
    val rootTitle: String = "Linkpoint Audio",
    val commuteBriefingTitle: String = "Spoken Briefing",
    val commuteBriefingEmptySubtitle: String = "No unread summaries",
    val commuteBriefingReadyCount: (Int) -> String = { count ->
        val template = if (count == 1) {
            MediaAudioPluralsKey.AUTO_MEDIA_COMMUTE_BRIEFING_READY.fallbackOne
        } else {
            MediaAudioPluralsKey.AUTO_MEDIA_COMMUTE_BRIEFING_READY.fallbackOther
        }
        String.format(LocaleFormatters.defaultLocale(), template, count)
    },
    val commuteBriefingPrivacyOnSuffix: String = "Privacy Shield on",
    val commuteBriefingPrivacyOffSuffix: String = "Privacy Shield off",
    val commuteBriefingRedactedSubtitle: String = "Privacy Shield active · Redacted briefing",
    val currentParcelTitle: String = "Current Parcel",
    val parcelMusicTitle: String = "Parcel Music",
    val parcelMediaTitle: String = "Parcel Audio Media",
    val customStreamTitle: String = "Custom Stream",
    val customStreamEmptySubtitle: String = "No custom stream set",
    val favoritesTitle: String = "Favorites",
    val favoritesEmptySubtitle: String = "No saved streams",
    val defaultMediaTitle: String = "Parcel audio",
) {
    fun formatCommuteBriefingSubtitle(snapshot: ParcelAudioBrowseSnapshot): String {
        if (snapshot.briefingPlaying) {
            if (snapshot.privacyShieldActive) {
                return commuteBriefingRedactedSubtitle
            }
            if (!snapshot.briefingActiveSubtitle.isNullOrBlank()) {
                return snapshot.briefingActiveSubtitle
            }
        }
        val privacySuffix = if (snapshot.privacyShieldActive || snapshot.hideLocation) {
            commuteBriefingPrivacyOnSuffix
        } else {
            commuteBriefingPrivacyOffSuffix
        }
        val countLabel = if (snapshot.briefingDigestCount <= 0) {
            commuteBriefingEmptySubtitle
        } else {
            commuteBriefingReadyCount(snapshot.briefingDigestCount)
        }
        return "$countLabel · $privacySuffix"
    }

    companion object {
        fun fromContext(context: Context): ParcelAudioBrowseLabels {
            val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
            return ParcelAudioBrowseLabels(
                rootTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_ROOT_TITLE),
                commuteBriefingTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING),
                commuteBriefingEmptySubtitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_EMPTY),
                commuteBriefingReadyCount = { count ->
                    MediaAudioHostBridge.getQuantityString(
                        localized,
                        MediaAudioPluralsKey.AUTO_MEDIA_COMMUTE_BRIEFING_READY,
                        count,
                        count,
                    )
                },
                commuteBriefingPrivacyOnSuffix = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_PRIVACY_ON),
                commuteBriefingPrivacyOffSuffix = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_PRIVACY_OFF),
                commuteBriefingRedactedSubtitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_READING_REDACTED),
                currentParcelTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_CURRENT_PARCEL),
                parcelMusicTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_PARCEL_MUSIC),
                parcelMediaTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_PARCEL_MEDIA),
                customStreamTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_CUSTOM_STREAM),
                customStreamEmptySubtitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_CUSTOM_STREAM_EMPTY),
                favoritesTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_FAVORITES),
                favoritesEmptySubtitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.AUTO_MEDIA_FAVORITES_EMPTY),
                defaultMediaTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.MEDIA_DEFAULT_TITLE),
            )
        }
    }
}

/**
 * Pure-Kotlin Media3 browse tree for Android Auto.
 *
 * Strictly capped at two browsable levels below root (`ROOT` -> `COMMUTE_BRIEFING` playable leaf
 * and `CURRENT_PARCEL` / `CUSTOM_STREAM` / `FAVORITES` -> playable leaf items) to meet Android Auto
 * driver-distraction guidelines, and omits parcel and region names whenever
 * [ParcelAudioBrowseSnapshot.hideLocation] is true.
 */
object ParcelAudioBrowseTree {
    const val MEDIA_ID_ROOT = "linkpoint_auto_root"
    const val MEDIA_ID_COMMUTE_BRIEFING = "linkpoint_auto_commute_briefing"
    const val MEDIA_ID_CURRENT_PARCEL = "linkpoint_auto_current_parcel"
    const val MEDIA_ID_CUSTOM_STREAM = "linkpoint_auto_custom_stream"
    const val MEDIA_ID_FAVORITES = "linkpoint_auto_favorites"
    const val MEDIA_ID_PARCEL_MUSIC = "linkpoint_auto_parcel_music"
    const val MEDIA_ID_PARCEL_MEDIA = "linkpoint_auto_parcel_media"
    const val MEDIA_ID_CUSTOM_RADIO = "linkpoint_auto_custom_radio"
    const val MEDIA_ID_BOOKMARK_PREFIX = "linkpoint_auto_bookmark:"

    /** All browsable parent IDs invalidated when Android Auto labels change locale. */
    val BROWSABLE_PARENT_IDS: List<String> = listOf(
        MEDIA_ID_ROOT,
        MEDIA_ID_CURRENT_PARCEL,
        MEDIA_ID_CUSTOM_STREAM,
        MEDIA_ID_FAVORITES,
    )

    fun bookmarkMediaId(bookmarkId: String): String = "$MEDIA_ID_BOOKMARK_PREFIX$bookmarkId"

    fun parseBookmarkId(mediaId: String?): String? {
        if (mediaId == null || !mediaId.startsWith(MEDIA_ID_BOOKMARK_PREFIX)) return null
        return mediaId.removePrefix(MEDIA_ID_BOOKMARK_PREFIX).takeIf { it.isNotBlank() }
    }

    fun rootItem(labels: ParcelAudioBrowseLabels = ParcelAudioBrowseLabels()): MediaItem = MediaItem.Builder()
        .setMediaId(MEDIA_ID_ROOT)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(labels.rootTitle)
                .setDisplayTitle(labels.rootTitle)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    fun childrenOf(
        parentId: String,
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels = ParcelAudioBrowseLabels(),
    ): List<MediaItem> = when (parentId) {
        MEDIA_ID_ROOT -> listOf(
            commuteBriefingItem(snapshot, labels),
            currentParcelFolder(snapshot, labels),
            customStreamFolder(snapshot, labels),
            favoritesFolder(snapshot, labels),
        )

        MEDIA_ID_CURRENT_PARCEL -> buildList {
            parcelMusicItem(snapshot, labels)?.let { add(it) }
            parcelMediaItem(snapshot, labels)?.let { add(it) }
        }

        MEDIA_ID_CUSTOM_STREAM -> buildList {
            customRadioItem(snapshot, labels)?.let { add(it) }
        }

        MEDIA_ID_FAVORITES -> snapshot.bookmarks.mapNotNull { bookmarkItem(it) }

        else -> emptyList()
    }

    fun itemFor(
        mediaId: String,
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels = ParcelAudioBrowseLabels(),
    ): MediaItem? = when (mediaId) {
        MEDIA_ID_ROOT -> rootItem(labels)

        MEDIA_ID_COMMUTE_BRIEFING -> commuteBriefingItem(snapshot, labels)

        MEDIA_ID_CURRENT_PARCEL -> currentParcelFolder(snapshot, labels)

        MEDIA_ID_CUSTOM_STREAM -> customStreamFolder(snapshot, labels)

        MEDIA_ID_FAVORITES -> favoritesFolder(snapshot, labels)

        MEDIA_ID_PARCEL_MUSIC -> parcelMusicItem(snapshot, labels)

        MEDIA_ID_PARCEL_MEDIA -> parcelMediaItem(snapshot, labels)

        MEDIA_ID_CUSTOM_RADIO -> customRadioItem(snapshot, labels)

        else -> {
            val bookmarkId = parseBookmarkId(mediaId)
            bookmarkId?.let { id ->
                snapshot.bookmarks.firstOrNull { it.id == id }?.let { bookmarkItem(it) }
            }
        }
    }

    /**
     * Voice/text search over the playable leaves (spoken briefing, parcel music, parcel media,
     * custom stream, and saved favorites), backing `MEDIA_PLAY_FROM_SEARCH` / Media3 `onSearch`.
     * A blank query returns every playable leaf; otherwise title/subtitle/media-id must contain
     * the query (case-insensitive). Browsable folders are never returned.
     */
    fun searchItems(
        query: String,
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels = ParcelAudioBrowseLabels(),
    ): List<MediaItem> {
        val leaves = buildList {
            add(commuteBriefingItem(snapshot, labels))
            parcelMusicItem(snapshot, labels)?.let { add(it) }
            parcelMediaItem(snapshot, labels)?.let { add(it) }
            customRadioItem(snapshot, labels)?.let { add(it) }
            snapshot.bookmarks.mapNotNull { bookmarkItem(it) }.forEach { add(it) }
        }
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return leaves
        return leaves.filter { item ->
            val metadata = item.mediaMetadata
            listOfNotNull(metadata.title, metadata.subtitle, metadata.displayTitle)
                .any { it.toString().lowercase().contains(needle) } ||
                item.mediaId.lowercase().contains(needle)
        }
    }

    /** Resolves incoming `onAddMediaItems` requests against the current browse tree. */
    fun resolveMediaItems(
        requestedItems: List<MediaItem>,
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels = ParcelAudioBrowseLabels(),
    ): List<MediaItem> = requestedItems.mapNotNull { requested ->
        val resolved = itemFor(requested.mediaId, snapshot, labels)
        if (resolved != null && resolved.mediaMetadata.isPlayable == true) {
            resolved
        } else {
            null
        }
    }

    private fun commuteBriefingItem(
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels,
    ): MediaItem {
        val subtitle = labels.formatCommuteBriefingSubtitle(snapshot)
        return MediaItem.Builder()
            .setMediaId(MEDIA_ID_COMMUTE_BRIEFING)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(labels.commuteBriefingTitle)
                    .setDisplayTitle(labels.commuteBriefingTitle)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                    .build(),
            )
            .build()
    }

    private fun currentParcelFolder(
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels,
    ): MediaItem {
        val locationSubtitle = if (snapshot.hideLocation) {
            null
        } else {
            ParcelAudioMediaMetadataMapper.formatLocationSubtitle(
                parcelName = snapshot.parcelName,
                regionName = snapshot.regionName,
            )
        }
        return MediaItem.Builder()
            .setMediaId(MEDIA_ID_CURRENT_PARCEL)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(labels.currentParcelTitle)
                    .setDisplayTitle(labels.currentParcelTitle)
                    .setSubtitle(locationSubtitle)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                    .build(),
            )
            .build()
    }

    private fun customStreamFolder(
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels,
    ): MediaItem {
        val subtitle = if (snapshot.customMusicUrl.isNotBlank()) {
            snapshot.musicMeta.station?.takeIf { it.isNotBlank() }
                ?: formatHostLabel(snapshot.customMusicUrl)
        } else {
            labels.customStreamEmptySubtitle
        }
        return MediaItem.Builder()
            .setMediaId(MEDIA_ID_CUSTOM_STREAM)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(labels.customStreamTitle)
                    .setDisplayTitle(labels.customStreamTitle)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                    .build(),
            )
            .build()
    }

    private fun parcelMusicItem(
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels,
    ): MediaItem? {
        val url = snapshot.parcelMusicUrl?.takeIf { it.isNotBlank() } ?: return null
        val display = ParcelAudioMediaMetadataMapper.toDisplayMetadata(
            meta = snapshot.musicMeta,
            parcelName = snapshot.parcelName,
            regionName = snapshot.regionName,
            fallbackTitle = labels.parcelMusicTitle,
            hideLocation = snapshot.hideLocation,
        )
        return MediaItem.Builder()
            .setMediaId(MEDIA_ID_PARCEL_MUSIC)
            .setUri(url)
            .setMediaMetadata(
                display.toMediaMetadata().buildUpon()
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                    .build(),
            )
            .build()
    }

    private fun parcelMediaItem(
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels,
    ): MediaItem? {
        val url = snapshot.parcelMediaUrl?.takeIf { it.isNotBlank() } ?: return null
        val display = ParcelAudioMediaMetadataMapper.toDisplayMetadata(
            meta = snapshot.mediaMeta,
            parcelName = snapshot.parcelName,
            regionName = snapshot.regionName,
            fallbackTitle = labels.parcelMediaTitle,
            hideLocation = snapshot.hideLocation,
        )
        return MediaItem.Builder()
            .setMediaId(MEDIA_ID_PARCEL_MEDIA)
            .setUri(url)
            .setMediaMetadata(
                display.toMediaMetadata().buildUpon()
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                    .build(),
            )
            .build()
    }

    private fun customRadioItem(
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels,
    ): MediaItem? {
        val url = snapshot.customMusicUrl.trim().takeIf { it.isNotEmpty() } ?: return null
        val display = ParcelAudioMediaMetadataMapper.toDisplayMetadata(
            meta = snapshot.musicMeta,
            parcelName = null,
            regionName = null,
            fallbackTitle = labels.customStreamTitle,
            hideLocation = true,
        )
        val subtitle = display.subtitle ?: formatHostLabel(url)
        return MediaItem.Builder()
            .setMediaId(MEDIA_ID_CUSTOM_RADIO)
            .setUri(url)
            .setMediaMetadata(
                display.toMediaMetadata().buildUpon()
                    .setSubtitle(subtitle)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                    .build(),
            )
            .build()
    }

    private fun favoritesFolder(
        snapshot: ParcelAudioBrowseSnapshot,
        labels: ParcelAudioBrowseLabels,
    ): MediaItem {
        val validBookmarks = snapshot.bookmarks.filter { StreamLibraryCodec.isAllowedBookmarkUrl(it.url) }
        val subtitle = validBookmarks.firstOrNull()?.label ?: labels.favoritesEmptySubtitle
        return MediaItem.Builder()
            .setMediaId(MEDIA_ID_FAVORITES)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(labels.favoritesTitle)
                    .setDisplayTitle(labels.favoritesTitle)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                    .build(),
            )
            .build()
    }

    private fun bookmarkItem(bookmark: StreamBookmark): MediaItem? {
        val url = bookmark.url.trim()
        if (!StreamLibraryCodec.isAllowedBookmarkUrl(url)) return null
        val label = bookmark.label.trim().ifEmpty { formatHostLabel(url) }
        val subtitle = formatHostLabel(url)
        return MediaItem.Builder()
            .setMediaId(bookmarkMediaId(bookmark.id))
            .setUri(url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(label)
                    .setDisplayTitle(label)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                    .build(),
            )
            .build()
    }

    internal fun formatHostLabel(rawUrl: String): String {
        val parsedHost = runCatching { URI(rawUrl.trim()).host?.takeIf { it.isNotBlank() } }.getOrNull()
        return parsedHost ?: rawUrl.trim()
    }
}

/**
 * Pure-Kotlin command router for Android Auto media selection and transport controls, enforcing
 * [ParcelAudioPlaybackControlLogic] metered Data Saver and master mute gates.
 */
class ParcelAudioAutoCommandRouter(
    private val isMasterMuted: () -> Boolean,
    private val isMeteredBlocked: () -> Boolean,
    private val onPlayDefault: () -> Unit,
    private val onPlayParcelMusic: () -> Boolean,
    private val onPlayParcelMedia: () -> Boolean,
    private val onPlayCustomStream: () -> Boolean,
    private val onPlayBookmark: (String) -> Boolean = { false },
    private val onPlayCommuteBriefing: () -> Boolean = { false },
    private val isBriefingActive: () -> Boolean = { false },
    private val onPauseBriefing: () -> Unit = {},
    private val onStopBriefing: () -> Unit = {},
    private val onPause: () -> Unit,
    private val onStop: () -> Unit,
) {
    fun canStartPlayback(): Boolean {
        if (!ParcelAudioPlaybackControlLogic.canResumeFromMediaControls(isMasterMuted())) return false
        if (isMeteredBlocked()) return false
        return true
    }

    /** Offline on-device TTS briefings respect master mute but remain allowed under metered Data Saver. */
    fun canStartBriefingPlayback(): Boolean = ParcelAudioPlaybackControlLogic.canResumeFromMediaControls(isMasterMuted())

    fun selectAndPlay(mediaId: String?): Boolean {
        if (mediaId == ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING) {
            if (!canStartBriefingPlayback()) return false
            return onPlayCommuteBriefing()
        }
        if (!canStartPlayback()) return false
        ParcelAudioBrowseTree.parseBookmarkId(mediaId)?.let { bookmarkId ->
            return onPlayBookmark(bookmarkId)
        }
        return when (mediaId) {
            ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC -> onPlayParcelMusic()

            ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MEDIA -> onPlayParcelMedia()

            ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO -> onPlayCustomStream()

            else -> {
                onPlayDefault()
                true
            }
        }
    }

    fun play(): Boolean {
        if (isBriefingActive()) {
            if (!canStartBriefingPlayback()) return false
            return onPlayCommuteBriefing()
        }
        if (!canStartPlayback()) return false
        onPlayDefault()
        return true
    }

    fun pause() {
        if (isBriefingActive()) {
            onPauseBriefing()
        } else {
            onPause()
        }
    }

    fun stop() {
        if (isBriefingActive()) {
            onStopBriefing()
        } else {
            onStop()
        }
    }
}

/**
 * Lightweight Media3 [SimpleBasePlayer] backing [ParcelAudioMediaLibraryService]'s single
 * authoritative `MediaLibrarySession`. Routes Android Auto, Bluetooth AVRCP, and notification
 * transport commands to [ParcelAudioPlayer] without spawning a duplicate `ExoPlayer` when idle.
 */
@OptIn(UnstableApi::class)
class ParcelAudioBridgePlayer(
    looper: Looper,
    private val router: ParcelAudioAutoCommandRouter,
) : SimpleBasePlayer(looper) {

    @Volatile
    private var active: Boolean = false

    @Volatile
    private var playing: Boolean = false

    @Volatile
    private var standby: Boolean = false

    @Volatile
    private var currentMediaId: String = ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC

    @Volatile
    private var currentMetadata: MediaMetadata = MediaMetadata.EMPTY

    @Volatile
    private var briefingActive: Boolean = false

    @Volatile
    private var briefingPlaying: Boolean = false

    @Volatile
    private var briefingMetadata: MediaMetadata = MediaMetadata.EMPTY

    private val mainHandler = Handler(looper)

    fun updatePlaybackState(
        isActive: Boolean,
        isPlaying: Boolean,
        metadata: MediaMetadata?,
        mediaId: String? = null,
        standby: Boolean = false,
    ) {
        active = isActive
        playing = isActive && isPlaying
        this.standby = !isActive && standby
        if (!isActive && standby) {
            currentMetadata = MediaMetadata.EMPTY
        } else if (metadata != null) {
            currentMetadata = metadata
        } else if (!isActive) {
            currentMetadata = MediaMetadata.EMPTY
        }
        if (!mediaId.isNullOrBlank()) {
            currentMediaId = mediaId
        }
        invalidateOnMainThread()
    }

    /**
     * Overlays Android Auto Now Playing metadata while a spoken briefing is active or paused,
     * restoring underlying radio metadata automatically once the briefing stops or finishes.
     */
    fun updateBriefingState(
        isActive: Boolean,
        isPlaying: Boolean,
        metadata: MediaMetadata?,
    ) {
        briefingActive = isActive
        briefingPlaying = isActive && isPlaying
        briefingMetadata = if (isActive && metadata != null) {
            metadata
        } else {
            MediaMetadata.EMPTY
        }
        invalidateOnMainThread()
    }

    private fun invalidateOnMainThread() {
        if (Looper.myLooper() == applicationLooper) {
            invalidateState()
        } else {
            val _ = mainHandler.post { invalidateState() }
        }
    }

    override fun getState(): State {
        val commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_STOP,
                Player.COMMAND_PREPARE,
                Player.COMMAND_SET_MEDIA_ITEM,
                Player.COMMAND_CHANGE_MEDIA_ITEMS,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_METADATA,
                Player.COMMAND_GET_TIMELINE,
            )
            .build()
        val effectiveActive = briefingActive || active
        val effectivePlaying = if (briefingActive) briefingPlaying else playing
        val effectiveStandby = !effectiveActive && standby
        val effectiveMediaId = if (briefingActive) {
            ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING
        } else {
            currentMediaId
        }
        val effectiveMetadata = when {
            briefingActive -> briefingMetadata
            effectiveStandby -> MediaMetadata.EMPTY
            else -> currentMetadata
        }
        val playbackState = when {
            effectivePlaying -> Player.STATE_READY
            effectiveActive -> Player.STATE_READY
            effectiveStandby -> Player.STATE_READY
            else -> Player.STATE_IDLE
        }
        val builder = State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(effectivePlaying, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState)
            .setPlaylistMetadata(effectiveMetadata)
        if (effectiveActive) {
            val item = MediaItem.Builder()
                .setMediaId(effectiveMediaId)
                .setMediaMetadata(effectiveMetadata)
                .build()
            val itemData = MediaItemData.Builder(effectiveMediaId)
                .setMediaItem(item)
                .setMediaMetadata(effectiveMetadata)
                .setIsDynamic(true)
                .build()
            val _ = builder.setPlaylist(listOf(itemData))
        } else if (effectiveStandby) {
            // Media3 SimpleBasePlayer requires a non-empty playlist whenever playbackState is
            // STATE_READY; use an empty-metadata standby placeholder so no stale track is shown.
            val standbyItem = MediaItem.Builder()
                .setMediaId(MEDIA_ID_HEADSET_PTT_STANDBY)
                .setMediaMetadata(MediaMetadata.EMPTY)
                .build()
            val standbyItemData = MediaItemData.Builder(MEDIA_ID_HEADSET_PTT_STANDBY)
                .setMediaItem(standbyItem)
                .setMediaMetadata(MediaMetadata.EMPTY)
                .setIsDynamic(true)
                .build()
            val _ = builder.setPlaylist(listOf(standbyItemData))
        }
        return builder.build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) {
            val _ = router.play()
        } else {
            router.pause()
        }
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        val _ = router.play()
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        router.stop()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        val targetItem = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: mediaItems.firstOrNull()
        if (targetItem != null) {
            if (targetItem.mediaId != ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING) {
                currentMediaId = targetItem.mediaId
                currentMetadata = targetItem.mediaMetadata
            }
            val _ = router.selectAndPlay(targetItem.mediaId)
        }
        return Futures.immediateVoidFuture()
    }
}

/**
 * Exported Media3 [MediaLibraryService] exposing Linkpoint's parcel audio and custom radio stream
 * to Android Auto, Bluetooth AVRCP, and [app.linkpoint.viewer.ViewerService] through one
 * authoritative [MediaLibrarySession] (`linkpoint_parcel_audio`).
 *
 * [app.linkpoint.viewer.ViewerService] remains the sole long-lived owner of
 * `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` and `MEDIA_NOTIFICATION_ID = 4`. Foreground starts
 * targeting this service (via [onStartCommand] or [onUpdateNotification] with
 * `startInForegroundRequired == true`) promote transiently with [TRANSIENT_MEDIA_NOTIFICATION_ID]
 * on [ViewerService.MEDIA_CHANNEL], route any media command cleanly without constructing
 * `ViewerHost`, and immediately release foreground state so ongoing playback ownership stays with
 * [ViewerService].
 */
@OptIn(UnstableApi::class)
class ParcelAudioMediaLibraryService : MediaLibraryService() {
    var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    var streamLibraryLoader: (Context) -> StreamLibrarySnapshot = { context ->
        StreamLibraryStore(StreamLibraryStore.defaultFile(context)).load()
    }

    var mediaButtonHandler: (Intent) -> Boolean = { intent ->
        MediaAudioHostBridge.dispatchBackgroundHeadsetPttMediaButton(applicationContext, intent)
    }

    @VisibleForTesting
    var startForegroundCompat: (Int, Notification, Int) -> Unit = { id, notification, fgsType ->
        ServiceCompat.startForeground(this, id, notification, fgsType)
    }

    @VisibleForTesting
    var notifyChildrenChangedCompat: (MediaLibrarySession, String, Int) -> Unit = { session, parentId, itemCount ->
        session.notifyChildrenChanged(parentId, itemCount, null)
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var destroyed: Boolean = false

    @Volatile
    @VisibleForTesting
    internal var activeLocaleConfiguration: Configuration? = null
        private set

    var librarySession: MediaLibrarySession? = null
        private set

    var bridgePlayer: ParcelAudioBridgePlayer? = null
        private set

    var libraryCallback: MediaLibrarySession.Callback? = null
        private set

    var lastTransientForegroundNotification: Notification? = null
        private set

    var lastTransientForegroundNotificationId: Int = 0
        private set

    var lastTransientForegroundServiceType: Int = 0
        private set

    private var commandRouter: ParcelAudioAutoCommandRouter? = null

    @Volatile
    private var attachedParcelAudio: ParcelAudioPlayer? = null

    @Volatile
    private var briefingObserverJob: Job? = null

    private val connectedAutoBrowsers = ConcurrentHashMap.newKeySet<String>()

    private var serviceScope: CoroutineScope? = null

    override fun onCreate() {
        super.onCreate()
        destroyed = false
        serviceScope = CoroutineScope(SupervisorJob() + ioDispatcher)
        val appContext = applicationContext
        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = {
                MediaAudioHostBridge.isMasterMuted(appContext)
            },
            isMeteredBlocked = {
                MediaAudioHostBridge.getActiveParcelAudio(appContext)?.browseStateSnapshot()?.meteredBlocked ?: false
            },
            onPlayDefault = {
                ensureParcelAudioAttached()?.playFromMediaControls()
            },
            onPlayParcelMusic = {
                ensureParcelAudioAttached()?.playParcelMusicFromMediaControls() ?: false
            },
            onPlayParcelMedia = {
                ensureParcelAudioAttached()?.playParcelMediaFromMediaControls() ?: false
            },
            onPlayCustomStream = {
                ensureParcelAudioAttached()?.playCustomStreamFromMediaControls() ?: false
            },
            onPlayBookmark = { bookmarkId ->
                ensureParcelAudioAttached()?.playBookmark(bookmarkId) ?: false
            },
            onPlayCommuteBriefing = {
                val briefing = MediaAudioHostBridge.getCommuteBriefingController(appContext)
                if (briefing != null) {
                    ensureBriefingObserverAttached(briefing)
                    briefing.startOrResume()
                } else {
                    false
                }
            },
            isBriefingActive = {
                MediaAudioHostBridge.getCommuteBriefingController(appContext)?.currentState?.isActive == true
            },
            onPauseBriefing = {
                MediaAudioHostBridge.getCommuteBriefingController(appContext)?.pause()
            },
            onStopBriefing = {
                MediaAudioHostBridge.getCommuteBriefingController(appContext)?.stop()
            },
            onPause = {
                MediaAudioHostBridge.getActiveParcelAudio(appContext)?.pauseFromMediaControls()
            },
            onStop = {
                MediaAudioHostBridge.getActiveParcelAudio(appContext)?.stopFromMediaControls()
            },
        )
        commandRouter = router
        val player = ParcelAudioBridgePlayer(Looper.getMainLooper(), router)
        bridgePlayer = player

        // Release any standalone MediaSession before creating the authoritative MediaLibrarySession
        // with the same SESSION_ID ("linkpoint_parcel_audio").
        val existingParcelAudio = MediaAudioHostBridge.getActiveParcelAudio(appContext)
        existingParcelAudio?.prepareForLibrarySession()

        val openIntent = MediaAudioHostBridge.createMainActivityIntent(appContext).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val sessionActivity = PendingIntent.getActivity(
            appContext,
            REQ_SESSION_ACTIVITY,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val callback = LibraryCallback()
        libraryCallback = callback
        val session = MediaLibrarySession.Builder(this, player, callback)
            .setId(ParcelAudioMediaSessionController.SESSION_ID)
            .setSessionActivity(sessionActivity)
            .build()
        librarySession = session

        if (existingParcelAudio != null) {
            attachToParcelAudio(existingParcelAudio, session, player)
        }
        MediaAudioHostBridge.getCommuteBriefingController(appContext)?.let { briefing ->
            ensureBriefingObserverAttached(briefing)
        }
        activeInstance = this
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val refreshContext = if (!newConfig.locales.isEmpty && newConfig.locales != resources.configuration.locales) {
            createConfigurationContext(newConfig)
        } else {
            this
        }
        refreshLocale(refreshContext)
    }

    /**
     * Notifies connected Media3 browsers to reload all browsable parent folders and rebuilds any
     * active or paused Spoken Briefing metadata using [refreshContext].
     *
     * Safe to call from any thread and during cold start when `ViewerHost` is not initialized.
     */
    fun refreshLocale(refreshContext: Context = applicationContext) {
        if (destroyed) return
        val localizedRefreshContext = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            MediaAudioHostBridge.wrapLocalizedContext(refreshContext)
        } else {
            refreshContext
        }
        activeLocaleConfiguration = runCatching {
            Configuration(localizedRefreshContext.resources.configuration)
        }.getOrNull()
        runOnMainThread {
            applyLocaleRefreshOnMainThread(localizedRefreshContext)
        }
    }

    private fun runOnMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            val _ = mainHandler.post(block)
        }
    }

    private fun currentLocaleContext(): Context {
        val config = activeLocaleConfiguration ?: return applicationContext
        return runCatching {
            applicationContext.createConfigurationContext(config)
        }.getOrDefault(applicationContext)
    }

    private fun applyLocaleRefreshOnMainThread(refreshContext: Context) {
        if (destroyed) return
        val session = librarySession
        if (session != null) {
            for (parentId in ParcelAudioBrowseTree.BROWSABLE_PARENT_IDS) {
                val _ = runCatching {
                    notifyChildrenChangedCompat(session, parentId, Int.MAX_VALUE)
                }
            }
        }
        val player = bridgePlayer
        val briefing = MediaAudioHostBridge.getCommuteBriefingController(applicationContext)
        if (player != null && briefing != null) {
            val briefingState = briefing.currentState
            if (briefingState.isActive) {
                val labels = ParcelAudioBrowseLabels.fromContext(refreshContext)
                player.updateBriefingState(
                    isActive = true,
                    isPlaying = briefingState.isPlaying,
                    metadata = buildBriefingMetadata(briefingState, labels),
                )
            }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // Invoke super with a null intent to satisfy MediaSessionService's @CallSuper
        // contract without triggering Media3's duplicate media-button dispatch or
        // long-lived notification ownership (handled by routeStartIntent below).
        val _ = super.onStartCommand(null, flags, startId)
        var promoted = false
        try {
            promoted = promoteTransientForeground()
            routeStartIntent(intent)
        } finally {
            if (promoted) {
                releaseTransientForeground()
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = librarySession

    override fun onUpdateNotification(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ) {
        if (!startInForegroundRequired) {
            // Bound-only notification updates remain silent so ViewerService stays the sole
            // long-lived owner of MEDIA_NOTIFICATION_ID = 4 and Media3 never posts ID 1001.
            return
        }
        if (promoteTransientForeground(session)) {
            releaseTransientForeground()
        }
    }

    override fun onDestroy() {
        destroyed = true
        activeLocaleConfiguration = null
        if (activeInstance === this) {
            activeInstance = null
        }
        connectedAutoBrowsers.clear()
        MediaAudioHostBridge.setCarModeMediaBrowserSessionActive(applicationContext, false)
        briefingObserverJob?.cancel()
        briefingObserverJob = null
        val scope = serviceScope
        serviceScope = null
        scope?.cancel()
        val session = librarySession
        librarySession = null
        val parcelAudio = attachedParcelAudio
        attachedParcelAudio = null
        if (session != null) {
            parcelAudio?.detachLibrarySession(session)
            session.release()
        }
        libraryCallback = null
        bridgePlayer = null
        commandRouter = null
        super.onDestroy()
    }

    private fun promoteTransientForeground(session: MediaSession? = librarySession): Boolean {
        val notification = buildTransientForegroundNotification(session)
        val fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        return try {
            startForegroundCompat(
                TRANSIENT_MEDIA_NOTIFICATION_ID,
                notification,
                fgsType,
            )
            lastTransientForegroundNotification = notification
            lastTransientForegroundNotificationId = TRANSIENT_MEDIA_NOTIFICATION_ID
            lastTransientForegroundServiceType = fgsType
            true
        } catch (e: SecurityException) {
            val _ = Log.w(TAG, "Transient startForeground rejected for type=$fgsType", e)
            false
        } catch (e: IllegalStateException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                val _ = Log.w(TAG, "Transient startForeground not allowed from background for type=$fgsType", e)
            } else {
                val _ = Log.w(TAG, "Transient startForeground failed with IllegalStateException for type=$fgsType", e)
            }
            false
        }
    }

    private fun releaseTransientForeground() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun buildTransientForegroundNotification(session: MediaSession?): Notification {
        val localized = MediaAudioHostBridge.wrapLocalizedContext(applicationContext)
        MediaAudioHostBridge.ensureMediaNotificationChannel(localized)
        val title = session?.player?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
            ?: bridgePlayer?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
            ?: MediaAudioHostBridge.getString(localized, MediaAudioStringKey.MEDIA_DEFAULT_TITLE)
        val openIntent = MediaAudioHostBridge.createMainActivityIntent(applicationContext).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val sessionActivity = PendingIntent.getActivity(
            applicationContext,
            REQ_SESSION_ACTIVITY,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(localized, MediaAudioHostBridge.mediaNotificationChannelId())
            .setContentTitle(title)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(sessionActivity)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
    }

    private fun routeStartIntent(intent: Intent?) {
        val action = intent?.action ?: return
        val router = commandRouter ?: return
        when (action) {
            Intent.ACTION_MEDIA_BUTTON -> {
                val keyEvent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_KEY_EVENT,
                    KeyEvent::class.java,
                ) ?: return
                if (keyEvent.action != KeyEvent.ACTION_DOWN || keyEvent.repeatCount != 0) {
                    return
                }
                when (keyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> {
                        val _ = router.play()
                    }

                    KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        router.pause()
                    }

                    KeyEvent.KEYCODE_MEDIA_STOP -> {
                        router.stop()
                    }

                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_HEADSETHOOK,
                    -> {
                        if (bridgePlayer?.playWhenReady == true) {
                            router.pause()
                        } else {
                            val _ = router.play()
                        }
                    }
                }
            }

            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> {
                val query = intent.getStringExtra(SearchManager.QUERY)?.trim().orEmpty()
                if (query.isEmpty()) {
                    val _ = router.play()
                    return
                }
                // Only inspect the active host snapshot so cold-start intents never construct
                // ViewerHost or trigger offline login.
                val snapshot = activeHostBrowseSnapshot() ?: return
                val labels = ParcelAudioBrowseLabels.fromContext(applicationContext)
                val match = ParcelAudioBrowseTree.searchItems(
                    query = query,
                    snapshot = snapshot,
                    labels = labels,
                ).firstOrNull { it.mediaMetadata.isPlayable == true }
                if (match != null) {
                    val _ = router.selectAndPlay(match.mediaId)
                } else {
                    val _ = router.play()
                }
            }
        }
    }

    private fun ensureParcelAudioAttached(): ParcelAudioPlayer? {
        val already = attachedParcelAudio
        if (already != null) return already
        val parcelAudio = MediaAudioHostBridge.getActiveParcelAudio(applicationContext) ?: return null
        val session = librarySession
        val player = bridgePlayer
        if (session != null && player != null) {
            attachToParcelAudio(parcelAudio, session, player)
        }
        return parcelAudio
    }

    private fun attachToParcelAudio(
        parcelAudio: ParcelAudioPlayer,
        session: MediaLibrarySession,
        player: ParcelAudioBridgePlayer,
    ) {
        if (attachedParcelAudio === parcelAudio) return
        attachedParcelAudio = parcelAudio
        parcelAudio.attachLibrarySession(session) { isActive, isPlaying, metadata, standby ->
            player.updatePlaybackState(
                isActive = isActive,
                isPlaying = isPlaying,
                metadata = metadata,
                standby = standby,
            )
        }
    }

    private fun buildBriefingMetadata(
        briefingState: CommuteBriefingBridgeState,
        labels: ParcelAudioBrowseLabels,
    ): MediaMetadata? = if (briefingState.isActive) {
        MediaMetadata.Builder()
            .setTitle(labels.commuteBriefingTitle)
            .setDisplayTitle(labels.commuteBriefingTitle)
            .setSubtitle(briefingState.activeSubtitle ?: labels.commuteBriefingTitle)
            .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
            .build()
    } else {
        null
    }

    private fun ensureBriefingObserverAttached(briefing: CommuteBriefingHostController) {
        if (briefingObserverJob?.isActive == true) return
        val scope = serviceScope ?: return
        briefingObserverJob = scope.launch {
            briefing.stateFlow.collect { briefingState ->
                runOnMainThread {
                    if (destroyed) return@runOnMainThread
                    val player = bridgePlayer ?: return@runOnMainThread
                    val labels = ParcelAudioBrowseLabels.fromContext(currentLocaleContext())
                    player.updateBriefingState(
                        isActive = briefingState.isActive,
                        isPlaying = briefingState.isPlaying,
                        metadata = buildBriefingMetadata(briefingState, labels),
                    )
                }
            }
        }
    }

    private fun activeHostBrowseSnapshot(): ParcelAudioBrowseSnapshot? {
        val parcelAudio = MediaAudioHostBridge.getActiveParcelAudio(applicationContext) ?: return null
        val session = librarySession
        val player = bridgePlayer
        if (attachedParcelAudio == null && session != null && player != null) {
            attachToParcelAudio(parcelAudio, session, player)
        }
        val briefing = MediaAudioHostBridge.getCommuteBriefingController(applicationContext)
        if (briefing != null) {
            ensureBriefingObserverAttached(briefing)
            val briefingState = briefing.currentState
            return parcelAudio.browseStateSnapshot().copy(
                briefingDigestCount = briefing.availableDigestCount(),
                briefingPlaying = briefingState.isPlaying,
                briefingActiveSubtitle = briefingState.activeSubtitle,
                privacyShieldActive = briefing.isPrivacyShieldActive(),
            )
        }
        return parcelAudio.browseStateSnapshot()
    }

    private suspend fun currentBrowseSnapshot(): ParcelAudioBrowseSnapshot {
        val appContext = applicationContext
        activeHostBrowseSnapshot()?.let { return it }
        return withContext(ioDispatcher) {
            val prefs = Prefs(appContext)
            val offlineBookmarks = streamLibraryLoader(appContext).bookmarks
            ParcelAudioBrowseSnapshot(
                connected = false,
                parcelName = null,
                regionName = null,
                parcelMusicUrl = null,
                musicMeta = StreamMeta(),
                parcelMediaUrl = null,
                mediaMeta = StreamMeta(),
                customMusicUrl = prefs.customMusicUrl.trim(),
                hideLocation = prefs.privacyShieldManualEnabled,
                masterMuted = false,
                meteredBlocked = false,
                isMusicPlaying = false,
                isMediaPlaying = false,
                bookmarks = offlineBookmarks,
                privacyShieldActive = prefs.privacyShieldManualEnabled,
            )
        }
    }

    private fun <T> browseFuture(
        buildResult: (ParcelAudioBrowseSnapshot, ParcelAudioBrowseLabels) -> T,
    ): ListenableFuture<T> {
        val labels = ParcelAudioBrowseLabels.fromContext(currentLocaleContext())
        activeHostBrowseSnapshot()?.let { snapshot ->
            return Futures.immediateFuture(buildResult(snapshot, labels))
        }
        val scope = serviceScope ?: return Futures.immediateCancelledFuture()
        val future = SettableFuture.create<T>()
        val job = scope.launch {
            try {
                val snapshot = currentBrowseSnapshot()
                ensureActive()
                val _ = future.set(buildResult(snapshot, labels))
            } catch (cancelled: CancellationException) {
                val _ = future.cancel(false)
                throw cancelled
            } catch (t: Throwable) {
                val _ = future.setException(t)
            }
        }
        val _ = job.invokeOnCompletion { cause ->
            if (!future.isDone) {
                when (cause) {
                    null, is CancellationException -> {
                        val _ = future.cancel(false)
                    }

                    else -> {
                        val _ = future.setException(cause)
                    }
                }
            }
        }
        future.addListener(
            {
                if (future.isCancelled) {
                    job.cancel()
                }
            },
            MoreExecutors.directExecutor(),
        )
        return future
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            if (MediaAudioHostBridge.isAndroidAutoBrowserPackage(controller.packageName)) {
                val _ = connectedAutoBrowsers.add(controller.packageName)
                MediaAudioHostBridge.setCarModeMediaBrowserSessionActive(applicationContext, true)
            }
            return super.onConnect(session, controller)
        }

        override fun onDisconnected(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ) {
            if (MediaAudioHostBridge.isAndroidAutoBrowserPackage(controller.packageName)) {
                val _ = connectedAutoBrowsers.remove(controller.packageName)
                MediaAudioHostBridge.setCarModeMediaBrowserSessionActive(
                    applicationContext,
                    connectedAutoBrowsers.isNotEmpty(),
                )
            }
            super.onDisconnected(session, controller)
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            if (isTrustedHeadsetPttMediaButtonCaller(session, controllerInfo) && mediaButtonHandler(intent)) {
                return true
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val labels = ParcelAudioBrowseLabels.fromContext(currentLocaleContext())
            return Futures.immediateFuture(
                LibraryResult.ofItem(ParcelAudioBrowseTree.rootItem(labels), params),
            )
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = browseFuture { snapshot, labels ->
            val children = ParcelAudioBrowseTree.childrenOf(
                parentId = parentId,
                snapshot = snapshot,
                labels = labels,
            )
            LibraryResult.ofItemList(ImmutableList.copyOf(children), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = browseFuture { snapshot, labels ->
            val item = ParcelAudioBrowseTree.itemFor(
                mediaId = mediaId,
                snapshot = snapshot,
                labels = labels,
            )
            if (item != null) {
                LibraryResult.ofItem(item, null)
            } else {
                LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            // Results are computed in onGetSearchResult from the
            // current browse snapshot; nothing to pre-fetch here.
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = browseFuture { snapshot, labels ->
            val results = ParcelAudioBrowseTree.searchItems(
                query = query,
                snapshot = snapshot,
                labels = labels,
            )
            val from = (page.coerceAtLeast(0) * pageSize.coerceAtLeast(1)).coerceAtMost(results.size)
            val to = (from + pageSize.coerceAtLeast(1)).coerceAtMost(results.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(results.subList(from, to)), params)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val requestedItems = mediaItems.toList()
            return browseFuture { snapshot, labels ->
                ParcelAudioBrowseTree.resolveMediaItems(
                    requestedItems = requestedItems,
                    snapshot = snapshot,
                    labels = labels,
                ).toMutableList()
            }
        }
    }

    companion object {
        private const val TAG = "ParcelAudioLibrary"
        private const val REQ_SESSION_ACTIVITY = 4002
        const val TRANSIENT_MEDIA_NOTIFICATION_ID = 5

        @Volatile
        var activeInstance: ParcelAudioMediaLibraryService? = null
            internal set

        /**
         * Refreshes Android Auto browse tree subscriptions and any active or paused Spoken
         * Briefing metadata on the currently running [ParcelAudioMediaLibraryService], if any.
         *
         * Safe to invoke from any thread and during cold start when `ViewerHost` is uninitialized.
         */
        fun refreshActiveLocale(context: Context) {
            activeInstance?.refreshLocale(context)
        }
    }
}

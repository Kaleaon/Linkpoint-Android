package app.linkpoint.viewer.audio

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationManager
import android.app.SearchManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamLibrarySnapshot
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.data.customMusicUrl
import app.linkpoint.viewer.notifications.MediaControlActionReceiver
import app.linkpoint.viewer.voice.HardwarePttBinding
import app.linkpoint.viewer.voice.HardwarePttKeyRouter
import app.linkpoint.viewer.voice.dispatchHardwarePttMediaButtonEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.w3c.dom.Element
import java.io.File
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class ParcelAudioMediaLibraryServiceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeManagedSession(
        val boundPlayer: Player,
    ) : ManagedMediaSession {
        var releaseCount: Int = 0
            private set

        override val mediaSession: MediaSession? = null

        override fun release() {
            releaseCount++
        }
    }

    private fun createStubPlayer(): Player {
        val emptyCommands = Player.Commands.Builder().build()
        return Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getAvailableCommands" -> emptyCommands

                "getMediaMetadata" -> MediaMetadata.EMPTY

                "getCurrentMediaItem" -> null

                "equals" -> false

                "hashCode" -> 42

                "toString" -> "StubPlayer"

                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Float::class.javaPrimitiveType -> 0f
                    Double::class.javaPrimitiveType -> 0.0
                    else -> null
                }
            }
        } as Player
    }

    @Test
    fun browseTreeExposesShallowTwoLevelHierarchyWithCurrentParcelAndCustomStream() {
        val snapshot = ParcelAudioBrowseSnapshot(
            connected = true,
            parcelName = "Club Neon",
            regionName = "CyberCity",
            parcelMusicUrl = "https://radio.example/club.mp3",
            parcelMediaUrl = "https://radio.example/ambient.ogg",
            customMusicUrl = "https://custom.example/stream.mp3",
            musicMeta = StreamMeta(nowPlaying = "Track A", station = "Neon FM"),
            mediaMeta = StreamMeta(nowPlaying = "Ocean Waves", station = "Ambient"),
            hideLocation = false,
            masterMuted = false,
            meteredBlocked = false,
            isMusicPlaying = false,
            isMediaPlaying = false,
        )

        val root = ParcelAudioBrowseTree.rootItem()
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_ROOT, root.mediaId)
        assertEquals(true, root.mediaMetadata.isBrowsable)
        assertEquals(false, root.mediaMetadata.isPlayable)

        val topLevel = ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_ROOT, snapshot)
        assertEquals(4, topLevel.size)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING, topLevel[0].mediaId)
        assertEquals(true, topLevel[0].mediaMetadata.isPlayable)
        assertEquals(false, topLevel[0].mediaMetadata.isBrowsable)
        assertTrue(ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING, snapshot).isEmpty())
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_CURRENT_PARCEL, topLevel[1].mediaId)
        assertEquals("Club Neon · CyberCity", topLevel[1].mediaMetadata.subtitle?.toString())
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_STREAM, topLevel[2].mediaId)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_FAVORITES, topLevel[3].mediaId)
        assertTrue(topLevel.drop(1).all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.isPlayable == false })

        val parcelChildren = ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_CURRENT_PARCEL, snapshot)
        assertEquals(2, parcelChildren.size)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC, parcelChildren[0].mediaId)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MEDIA, parcelChildren[1].mediaId)
        assertTrue(parcelChildren.all { it.mediaMetadata.isPlayable == true && it.mediaMetadata.isBrowsable == false })

        // Verify depth is capped at 2 levels below root (leaf nodes have no children).
        assertTrue(ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC, snapshot).isEmpty())
        assertTrue(ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MEDIA, snapshot).isEmpty())

        val customChildren = ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_STREAM, snapshot)
        assertEquals(1, customChildren.size)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO, customChildren[0].mediaId)
        assertEquals(true, customChildren[0].mediaMetadata.isPlayable)
        assertTrue(ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO, snapshot).isEmpty())

        val resolved = ParcelAudioBrowseTree.resolveMediaItems(
            requestedItems = listOf(
                MediaItem.Builder().setMediaId(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC).build(),
                MediaItem.Builder().setMediaId(ParcelAudioBrowseTree.MEDIA_ID_CURRENT_PARCEL).build(),
                MediaItem.Builder().setMediaId("unknown").build(),
            ),
            snapshot = snapshot,
        )
        assertEquals(1, resolved.size)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC, resolved[0].mediaId)
    }

    @Test
    fun offlineCustomStreamIsBrowsableAndPlayableWithoutParcel() {
        val snapshot = ParcelAudioBrowseSnapshot(
            connected = false,
            parcelName = null,
            regionName = null,
            parcelMusicUrl = null,
            parcelMediaUrl = null,
            customMusicUrl = "https://somafm.example/groovesalad.pls",
            musicMeta = StreamMeta(),
            mediaMeta = StreamMeta(),
            hideLocation = false,
            masterMuted = false,
            meteredBlocked = false,
            isMusicPlaying = false,
            isMediaPlaying = false,
        )

        assertTrue(ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_CURRENT_PARCEL, snapshot).isEmpty())
        val customItems = ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_STREAM, snapshot)
        assertEquals(1, customItems.size)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO, customItems[0].mediaId)
        assertEquals("somafm.example", customItems[0].mediaMetadata.subtitle?.toString())
    }

    @Test
    fun hideLocationOmitsParcelAndRegionFromMetadataAndBrowseTree() {
        val display = ParcelAudioMediaMetadataMapper.toDisplayMetadata(
            meta = StreamMeta(nowPlaying = "Track 1", station = "Radio X"),
            parcelName = "Secret Base",
            regionName = "Hidden Sim",
            fallbackTitle = "Parcel audio",
            hideLocation = true,
        )
        assertEquals("Track 1", display.title)
        assertEquals("Radio X", display.artist)
        assertNull(display.subtitle)

        val noIcyDisplay = ParcelAudioMediaMetadataMapper.toDisplayMetadata(
            meta = StreamMeta(),
            parcelName = "Secret Base",
            regionName = "Hidden Sim",
            fallbackTitle = "Parcel audio",
            hideLocation = true,
        )
        assertEquals("Parcel audio", noIcyDisplay.title)
        assertNull(noIcyDisplay.artist)
        assertNull(noIcyDisplay.subtitle)

        val snapshot = ParcelAudioBrowseSnapshot(
            connected = true,
            parcelName = "Secret Base",
            regionName = "Hidden Sim",
            parcelMusicUrl = "https://radio.example/live.mp3",
            parcelMediaUrl = "https://radio.example/media.mp3",
            customMusicUrl = "",
            musicMeta = StreamMeta(),
            mediaMeta = StreamMeta(),
            hideLocation = true,
            masterMuted = false,
            meteredBlocked = false,
            isMusicPlaying = false,
            isMediaPlaying = false,
        )
        val currentParcel = ParcelAudioBrowseTree.itemFor(ParcelAudioBrowseTree.MEDIA_ID_CURRENT_PARCEL, snapshot)
        assertNotNull(currentParcel)
        assertNull(currentParcel!!.mediaMetadata.subtitle)

        val parcelMusic = ParcelAudioBrowseTree.itemFor(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC, snapshot)
        assertNotNull(parcelMusic)
        assertFalse(parcelMusic!!.mediaMetadata.title.toString().contains("Secret Base"))
        assertNull(parcelMusic.mediaMetadata.subtitle)
        assertNull(parcelMusic.mediaMetadata.artist)
    }

    @Test
    fun autoCommandRouterEnforcesMasterMuteAndMeteredDataSaverGates() {
        var masterMuted = false
        var meteredBlocked = false
        val events = mutableListOf<String>()

        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { masterMuted },
            isMeteredBlocked = { meteredBlocked },
            onPlayDefault = { events += "default" },
            onPlayParcelMusic = {
                events += "music"
                true
            },
            onPlayParcelMedia = {
                events += "media"
                true
            },
            onPlayCustomStream = {
                events += "custom"
                true
            },
            onPause = { events += "pause" },
            onStop = { events += "stop" },
        )

        assertTrue(router.selectAndPlay(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC))
        assertTrue(router.selectAndPlay(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MEDIA))
        assertTrue(router.selectAndPlay(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO))
        assertEquals(listOf("music", "media", "custom"), events)

        masterMuted = true
        assertFalse(router.canStartPlayback())
        assertFalse(router.selectAndPlay(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC))
        assertFalse(router.play())

        masterMuted = false
        meteredBlocked = true
        assertFalse(router.canStartPlayback())
        assertFalse(router.selectAndPlay(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO))

        // Pause and stop always pass through even when playback start is gated.
        router.pause()
        router.stop()
        assertEquals(listOf("music", "media", "custom", "pause", "stop"), events)
    }

    @Test
    fun favoritesFolderExposesPlayableBookmarkLeavesInTwoLevelTreeAndSearch() {
        val validBookmark = StreamBookmark(
            id = "bm-neon",
            label = "Club Neon DJ",
            url = "https://neon.example/live.mp3",
            createdAtMs = 1_000L,
        )
        val invalidBookmark = StreamBookmark(
            id = "bm-local",
            label = "Blocked Local",
            url = "http://127.0.0.1:8000/stream",
            createdAtMs = 1_001L,
        )
        val snapshot = ParcelAudioBrowseSnapshot(
            connected = false,
            parcelName = "Secret Base",
            regionName = "Hidden Sim",
            parcelMusicUrl = null,
            parcelMediaUrl = null,
            customMusicUrl = "",
            musicMeta = StreamMeta(),
            mediaMeta = StreamMeta(),
            hideLocation = true,
            masterMuted = false,
            meteredBlocked = false,
            isMusicPlaying = false,
            isMediaPlaying = false,
            bookmarks = listOf(validBookmark, invalidBookmark),
        )

        val favorites = ParcelAudioBrowseTree.childrenOf(ParcelAudioBrowseTree.MEDIA_ID_FAVORITES, snapshot)
        assertEquals(1, favorites.size)
        val leaf = favorites.single()
        assertEquals(ParcelAudioBrowseTree.bookmarkMediaId("bm-neon"), leaf.mediaId)
        assertEquals("Club Neon DJ", leaf.mediaMetadata.title?.toString())
        assertEquals("neon.example", leaf.mediaMetadata.subtitle?.toString())
        assertEquals(true, leaf.mediaMetadata.isPlayable)
        assertEquals(false, leaf.mediaMetadata.isBrowsable)
        assertEquals(MediaMetadata.MEDIA_TYPE_RADIO_STATION, leaf.mediaMetadata.mediaType)
        // Strict two-level depth cap: bookmark leaf has no children.
        assertTrue(ParcelAudioBrowseTree.childrenOf(leaf.mediaId, snapshot).isEmpty())

        // itemFor and resolveMediaItems resolve the bookmark leaf.
        assertNotNull(ParcelAudioBrowseTree.itemFor(leaf.mediaId, snapshot))
        val resolved = ParcelAudioBrowseTree.resolveMediaItems(
            requestedItems = listOf(
                MediaItem.Builder().setMediaId(leaf.mediaId).build(),
                MediaItem.Builder().setMediaId(ParcelAudioBrowseTree.MEDIA_ID_FAVORITES).build(),
            ),
            snapshot = snapshot,
        )
        assertEquals(1, resolved.size)
        assertEquals(leaf.mediaId, resolved.single().mediaId)

        // searchItems matches bookmark label and hostname, never returning folders.
        val byLabel = ParcelAudioBrowseTree.searchItems("Club Neon", snapshot)
        assertEquals(listOf(leaf.mediaId), byLabel.map { it.mediaId })
        val byHost = ParcelAudioBrowseTree.searchItems("neon.example", snapshot)
        assertEquals(listOf(leaf.mediaId), byHost.map { it.mediaId })
        assertTrue(ParcelAudioBrowseTree.searchItems("Favorites", snapshot).isEmpty())
    }

    @Test
    fun autoCommandRouterRoutesBookmarkSelectionUnderMuteAndMeteredGates() {
        var masterMuted = false
        var meteredBlocked = false
        val playedBookmarks = mutableListOf<String>()

        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { masterMuted },
            isMeteredBlocked = { meteredBlocked },
            onPlayDefault = {},
            onPlayParcelMusic = { true },
            onPlayParcelMedia = { true },
            onPlayCustomStream = { true },
            onPlayBookmark = { id ->
                playedBookmarks += id
                true
            },
            onPause = {},
            onStop = {},
        )

        val mediaId = ParcelAudioBrowseTree.bookmarkMediaId("bm-123")
        assertTrue(router.selectAndPlay(mediaId))
        assertEquals(listOf("bm-123"), playedBookmarks)

        masterMuted = true
        assertFalse(router.selectAndPlay(mediaId))

        masterMuted = false
        meteredBlocked = true
        assertFalse(router.selectAndPlay(mediaId))
        assertEquals(listOf("bm-123"), playedBookmarks)
    }

    @Test
    fun controllerPreventsDuplicateStandaloneSessionsWhenExternalLibrarySessionIsAttached() {
        val createdStandalone = mutableListOf<FakeManagedSession>()
        val controller = ParcelAudioMediaSessionController(
            sessionFactory = { player ->
                FakeManagedSession(player).also { createdStandalone += it }
            },
            onPlayCommand = {},
            onPauseCommand = {},
            onStopCommand = {},
        )

        val player = createStubPlayer()
        // Start with standalone session active.
        controller.sync(
            player = player,
            active = true,
            meta = StreamMeta(nowPlaying = "Track 1"),
            parcelName = "Club A",
            regionName = "Region A",
            fallbackTitle = "Parcel audio",
            isPlaying = true,
        )
        assertEquals(1, createdStandalone.size)
        assertEquals(0, createdStandalone[0].releaseCount)

        // When ParcelAudioMediaLibraryService takes over, standalone session is released first.
        controller.releaseStandaloneSession()
        assertEquals(1, createdStandalone[0].releaseCount)

        val context: Context = ApplicationProvider.getApplicationContext()
        val bridgePlayer = ParcelAudioBridgePlayer(
            looper = Looper.getMainLooper(),
            router = ParcelAudioAutoCommandRouter(
                isMasterMuted = { false },
                isMeteredBlocked = { false },
                onPlayDefault = {},
                onPlayParcelMusic = { true },
                onPlayParcelMedia = { true },
                onPlayCustomStream = { true },
                onPause = {},
                onStop = {},
            ),
        )
        val externalSession = MediaSession.Builder(context, bridgePlayer)
            .setId("${ParcelAudioMediaSessionController.SESSION_ID}_test")
            .build()
        try {
            controller.attachExternalSession(externalSession)
            assertTrue(controller.isSessionActive)
            assertTrue(controller.hasExternalSession)

            // Subsequent sync updates notification state without spawning a duplicate standalone session.
            controller.sync(
                player = player,
                active = true,
                meta = StreamMeta(nowPlaying = "Track 2"),
                parcelName = "Club A",
                regionName = "Region A",
                fallbackTitle = "Parcel audio",
                isPlaying = true,
                hideLocation = true,
            )
            assertEquals(1, createdStandalone.size)
            assertEquals("Track 2", controller.currentMediaMetadata?.title?.toString())
            assertNull(controller.currentMediaMetadata?.subtitle)

            controller.detachExternalSession(externalSession)
            assertFalse(controller.isSessionActive)
            assertFalse(controller.hasExternalSession)
        } finally {
            externalSession.release()
            bridgePlayer.release()
        }
    }

    @Test
    fun androidAutoDescriptorAndManifestDeclarationMatchRequirements() {
        val descFile = locateAppFile("src/main/res/xml/automotive_app_desc.xml")
        assertTrue("Expected automotive_app_desc.xml to exist", descFile.exists())
        val descXml = descFile.readText()
        assertTrue(descXml.contains("""<uses name="media" />"""))
        assertTrue(descXml.contains("""<uses name="notification" />"""))

        val manifestFile = locateAppFile("src/main/AndroidManifest.xml")
        assertTrue("Expected AndroidManifest.xml to exist", manifestFile.exists())
        val manifestXml = manifestFile.readText()
        assertTrue(manifestXml.contains("""android:appCategory="game""""))
        assertTrue(manifestXml.contains("""android:name="com.google.android.gms.car.application""""))
        assertTrue(manifestXml.contains("""android:resource="@xml/automotive_app_desc""""))
        assertTrue(manifestXml.contains("""android:name="app.linkpoint.viewer.audio.ParcelAudioMediaLibraryService""""))
        assertTrue(manifestXml.contains("""androidx.media3.session.MediaLibraryService"""))
        assertTrue(manifestXml.contains("""android.media.browse.MediaBrowserService"""))
        assertTrue(
            manifestXml.contains(
                """android:name=".notifications.ChatDirectReplyReceiver"
            android:exported="false"""",
            ),
        )
    }

    @Test
    fun offlineBrowseSnapshotLoadsSavedBookmarksWithoutViewerHostAndScrubsLegacyTracks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)
        val libraryFile = StreamLibraryStore.defaultFile(app)
        libraryFile.parentFile?.mkdirs()
        libraryFile.writeText(
            """
            {
              "schemaVersion": 1,
              "trackJournal": [
                {
                  "id": "legacy-track",
                  "title": "Should Be Scrubbed",
                  "streamUrl": "https://radio.example/old.mp3",
                  "recordedAtMs": 1700000100000,
                  "parcelName": "Private Club",
                  "regionName": "Private Region"
                }
              ],
              "bookmarks": [
                {
                  "id": "fav-1",
                  "label": "Offline Favorites Radio",
                  "url": "https://radio.example/fav.mp3",
                  "createdAtMs": 1700000000000
                }
              ]
            }
            """.trimIndent(),
            Charsets.UTF_8,
        )
        try {
            val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
            try {
                val service = controller.get()
                val session = requireNotNull(service.librarySession)
                val callback = requireNotNull(service.libraryCallback)
                val browser = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                    "com.example.auto",
                    1000,
                    10000,
                    1,
                    1,
                    true,
                    Bundle.EMPTY,
                )
                val childrenResult = callback.onGetChildren(
                    session,
                    browser,
                    ParcelAudioBrowseTree.MEDIA_ID_FAVORITES,
                    0,
                    20,
                    null,
                ).get(5, TimeUnit.SECONDS)
                assertNull("Offline browse must not initialize ViewerHost", app.hostOrNull)
                assertEquals(1, childrenResult.value?.size)
                val bookmarkItem = requireNotNull(childrenResult.value?.single())
                assertEquals(ParcelAudioBrowseTree.bookmarkMediaId("fav-1"), bookmarkItem.mediaId)
                assertEquals("Offline Favorites Radio", bookmarkItem.mediaMetadata.title?.toString())

                val scrubbedDisk = libraryFile.readText(Charsets.UTF_8)
                assertFalse(scrubbedDisk.contains("Should Be Scrubbed"))
                assertTrue(scrubbedDisk.contains("Offline Favorites Radio"))
            } finally {
                val _ = controller.destroy()
            }
        } finally {
            val _ = libraryFile.delete()
        }
    }

    @Test
    fun coldPlaybackHandlersDoNotInitializeViewerHostAndKeepBridgePlayerIdle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
        val service = controller.create().get()
        try {
            assertNull("Service onCreate must not initialize ViewerHost", app.hostOrNull)
            val player = requireNotNull(service.bridgePlayer)

            player.playWhenReady = true
            assertNull("handleSetPlayWhenReady(true) must not initialize ViewerHost", app.hostOrNull)

            player.prepare()
            assertNull("handlePrepare() must not initialize ViewerHost", app.hostOrNull)

            val mediaIds = listOf(
                ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING,
                ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC,
                ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MEDIA,
                ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO,
                ParcelAudioBrowseTree.bookmarkMediaId("bm-cold"),
                "unknown_default_item",
            )
            for (mediaId in mediaIds) {
                val item = MediaItem.Builder().setMediaId(mediaId).build()
                player.setMediaItems(mutableListOf(item), 0, 0L)
                assertNull("handleSetMediaItems($mediaId) must not initialize ViewerHost", app.hostOrNull)
            }

            player.playWhenReady = false
            player.stop()
            assertNull("Pause/stop on cold service must not initialize ViewerHost", app.hostOrNull)

            assertEquals(Player.STATE_IDLE, player.playbackState)
            assertFalse(player.playWhenReady)
        } finally {
            val _ = controller.destroy()
        }
    }

    @Test
    fun coldBrowseCallbacksLoadStreamLibraryOnIoDispatcherWithoutInitializingHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        Prefs(app).customMusicUrl = "https://custom.example/radio.mp3"
        val bookmark = StreamBookmark(
            id = "bm-auto",
            label = "Auto Station",
            url = "https://auto.example/live.mp3",
            createdAtMs = 42_000L,
        )
        assertTrue(
            StreamLibraryStore(StreamLibraryStore.defaultFile(app))
                .save(StreamLibrarySnapshot(bookmarks = listOf(bookmark))),
        )

        val ioThreadName = "test-media-browse-io"
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, ioThreadName)
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val loaderThreads = Collections.synchronizedList(mutableListOf<String>())
        val callerThreadName = Thread.currentThread().name
        val mainThread = Looper.getMainLooper().thread

        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
        val service = controller.get()
        service.ioDispatcher = ioDispatcher
        service.streamLibraryLoader = { ctx ->
            val current = Thread.currentThread()
            assertNotEquals("StreamLibraryStore.load() must not run on caller thread", callerThreadName, current.name)
            assertTrue("StreamLibraryStore.load() must not run on main looper thread", current !== mainThread)
            loaderThreads += current.name
            StreamLibraryStore(StreamLibraryStore.defaultFile(ctx)).load()
        }

        val _ = controller.create()
        try {
            val session = requireNotNull(service.librarySession)
            val callback = requireNotNull(service.libraryCallback)
            val browser = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                "com.example.auto",
                1001,
                10001,
                1,
                1,
                true,
                Bundle.EMPTY,
            )

            val childrenResult = callback.onGetChildren(
                session,
                browser,
                ParcelAudioBrowseTree.MEDIA_ID_FAVORITES,
                0,
                20,
                null,
            ).get(5, TimeUnit.SECONDS)
            assertEquals(1, childrenResult.value?.size)
            assertEquals(ParcelAudioBrowseTree.bookmarkMediaId("bm-auto"), childrenResult.value?.single()?.mediaId)

            val itemResult = callback.onGetItem(
                session,
                browser,
                ParcelAudioBrowseTree.bookmarkMediaId("bm-auto"),
            ).get(5, TimeUnit.SECONDS)
            assertEquals("Auto Station", itemResult.value?.mediaMetadata?.title?.toString())

            val searchResult = callback.onGetSearchResult(
                session,
                browser,
                "Auto Station",
                0,
                20,
                null,
            ).get(5, TimeUnit.SECONDS)
            assertEquals(
                listOf(ParcelAudioBrowseTree.bookmarkMediaId("bm-auto")),
                searchResult.value?.map { it.mediaId },
            )

            val resolvedItems = callback.onAddMediaItems(
                session,
                browser,
                mutableListOf(
                    MediaItem.Builder().setMediaId(ParcelAudioBrowseTree.bookmarkMediaId("bm-auto")).build(),
                    MediaItem.Builder().setMediaId(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO).build(),
                ),
            ).get(5, TimeUnit.SECONDS)
            assertEquals(
                listOf(
                    ParcelAudioBrowseTree.bookmarkMediaId("bm-auto"),
                    ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO,
                ),
                resolvedItems.map { it.mediaId },
            )

            assertEquals(4, loaderThreads.size)
            assertTrue(
                "Expected all loads on IO dispatcher thread, got $loaderThreads",
                loaderThreads.all { it.startsWith(ioThreadName) },
            )
            assertNull("Offline browse callbacks must not initialize ViewerHost", app.hostOrNull)
        } finally {
            val _ = controller.destroy()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun destroyingServiceCancelsPendingOfflineBrowseFutures() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-media-browse-cancel-io")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val loaderStarted = CountDownLatch(1)
        val allowLoaderFinish = CountDownLatch(1)

        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
        val service = controller.get()
        service.ioDispatcher = ioDispatcher
        service.streamLibraryLoader = { _ ->
            loaderStarted.countDown()
            val _ = allowLoaderFinish.await(5, TimeUnit.SECONDS)
            StreamLibrarySnapshot()
        }

        val _ = controller.create()
        val session = requireNotNull(service.librarySession)
        val callback = requireNotNull(service.libraryCallback)
        val browser = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            "com.example.auto",
            1002,
            10002,
            1,
            1,
            true,
            Bundle.EMPTY,
        )

        val pendingFuture = callback.onGetChildren(
            session,
            browser,
            ParcelAudioBrowseTree.MEDIA_ID_FAVORITES,
            0,
            20,
            null,
        )
        try {
            assertTrue("Expected offline browse IO to start", loaderStarted.await(5, TimeUnit.SECONDS))
            val _ = controller.destroy()
            allowLoaderFinish.countDown()

            var sawCancellation = false
            try {
                val _ = pendingFuture.get(5, TimeUnit.SECONDS)
            } catch (_: CancellationException) {
                sawCancellation = true
            }
            assertTrue("Pending browse future should cancel when service is destroyed", sawCancellation || pendingFuture.isCancelled)

            val postDestroyFuture = callback.onGetChildren(
                session,
                browser,
                ParcelAudioBrowseTree.MEDIA_ID_FAVORITES,
                0,
                20,
                null,
            )
            assertTrue("Browse calls after onDestroy must return cancelled future", postDestroyFuture.isCancelled)
        } finally {
            allowLoaderFinish.countDown()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun warmViewerHostAttachesPlaysAndServesBrowseSynchronouslyWithoutOfflineDiskIo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        assertSame(warmHost, app.hostOrNull)

        Prefs(app).customMusicUrl = "https://warm.example/custom.mp3"
        val savedBookmark = requireNotNull(
            warmHost.parcelAudio.addBookmark(
                label = "Warm Station",
                url = "https://warm.example/bookmark.mp3",
            ),
        )
        val offlineLoaderCalls = AtomicInteger(0)

        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
        val service = controller.get()
        service.streamLibraryLoader = { ctx ->
            val _ = offlineLoaderCalls.incrementAndGet()
            StreamLibraryStore(StreamLibraryStore.defaultFile(ctx)).load()
        }

        val _ = controller.create()
        try {
            val session = requireNotNull(service.librarySession)
            val callback = requireNotNull(service.libraryCallback)
            val player = requireNotNull(service.bridgePlayer)
            val browser = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                "com.example.auto",
                1003,
                10003,
                1,
                1,
                true,
                Bundle.EMPTY,
            )

            // Fast-path synchronous browse reads from in-memory ViewerHost snapshot without disk IO.
            val childrenFuture = callback.onGetChildren(
                session,
                browser,
                ParcelAudioBrowseTree.MEDIA_ID_FAVORITES,
                0,
                20,
                null,
            )
            assertTrue("Warm browse should complete synchronously", childrenFuture.isDone)
            assertEquals(
                listOf(ParcelAudioBrowseTree.bookmarkMediaId(savedBookmark.id)),
                childrenFuture.get().value?.map { it.mediaId },
            )

            val itemFuture = callback.onGetItem(
                session,
                browser,
                ParcelAudioBrowseTree.bookmarkMediaId(savedBookmark.id),
            )
            assertTrue(itemFuture.isDone)
            assertEquals("Warm Station", itemFuture.get().value?.mediaMetadata?.title?.toString())

            val searchFuture = callback.onGetSearchResult(
                session,
                browser,
                "Warm Station",
                0,
                20,
                null,
            )
            assertTrue(searchFuture.isDone)
            assertEquals(
                listOf(ParcelAudioBrowseTree.bookmarkMediaId(savedBookmark.id)),
                searchFuture.get().value?.map { it.mediaId },
            )

            val addFuture = callback.onAddMediaItems(
                session,
                browser,
                mutableListOf(
                    MediaItem.Builder().setMediaId(ParcelAudioBrowseTree.bookmarkMediaId(savedBookmark.id)).build(),
                ),
            )
            assertTrue(addFuture.isDone)
            assertEquals(
                listOf(ParcelAudioBrowseTree.bookmarkMediaId(savedBookmark.id)),
                addFuture.get().map { it.mediaId },
            )
            assertEquals(0, offlineLoaderCalls.get())

            // Playback commands attach and route to the initialized ViewerHost.parcelAudio normally.
            val customItem = MediaItem.Builder()
                .setMediaId(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_RADIO)
                .build()
            player.setMediaItems(mutableListOf(customItem), 0, 0L)
            assertEquals("https://warm.example/custom.mp3", warmHost.parcelAudio.browseStateSnapshot().customMusicUrl)

            val bookmarkItem = MediaItem.Builder()
                .setMediaId(ParcelAudioBrowseTree.bookmarkMediaId(savedBookmark.id))
                .build()
            player.setMediaItems(mutableListOf(bookmarkItem), 0, 0L)
            val updatedBookmark = warmHost.parcelAudio.browseStateSnapshot().bookmarks.first { it.id == savedBookmark.id }
            assertTrue(
                "Playing bookmark through bridgePlayer should update lastPlayedAtMs",
                (updatedBookmark.lastPlayedAtMs ?: 0L) > 0L,
            )
            assertEquals("https://warm.example/bookmark.mp3", warmHost.parcelAudio.browseStateSnapshot().customMusicUrl)

            player.prepare()
            player.playWhenReady = true
            assertSame(warmHost, app.hostOrNull)
        } finally {
            val _ = controller.destroy()
        }
    }

    @Test
    fun manifestDeclaresMediaPlaybackForegroundServiceTypeOnViewerAndLibraryServices() {
        val manifestFile = locateAppFile("src/main/AndroidManifest.xml")
        assertTrue("Expected AndroidManifest.xml to exist", manifestFile.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val services = doc.getElementsByTagName("service")

        val mediaPlaybackOwners = mutableSetOf<String>()
        var viewerServiceElement: Element? = null
        var libraryServiceElement: Element? = null
        for (i in 0 until services.length) {
            val element = services.item(i) as? Element ?: continue
            val name = element.getAttribute("android:name")
            val fgsTypes = element.getAttribute("android:foregroundServiceType")
                .split('|')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if ("mediaPlayback" in fgsTypes) {
                mediaPlaybackOwners += name
            }
            if (name == ".ViewerService") {
                viewerServiceElement = element
            }
            if (name == "app.linkpoint.viewer.audio.ParcelAudioMediaLibraryService") {
                libraryServiceElement = element
            }
        }

        assertEquals(
            "Only .ViewerService and ParcelAudioMediaLibraryService may declare foregroundServiceType=mediaPlayback",
            setOf(".ViewerService", "app.linkpoint.viewer.audio.ParcelAudioMediaLibraryService"),
            mediaPlaybackOwners,
        )
        assertNotNull("Expected .ViewerService in manifest", viewerServiceElement)
        val viewerTypes = viewerServiceElement!!.getAttribute("android:foregroundServiceType")
            .split('|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        assertEquals(
            "ViewerService must preserve its existing foreground service types",
            setOf("remoteMessaging", "microphone", "mediaPlayback"),
            viewerTypes,
        )

        assertNotNull("Expected ParcelAudioMediaLibraryService in manifest", libraryServiceElement)
        val libraryEl = libraryServiceElement!!
        assertEquals(
            "ParcelAudioMediaLibraryService must remain exported for Android Auto / AVRCP",
            "true",
            libraryEl.getAttribute("android:exported"),
        )
        assertEquals(
            "ParcelAudioMediaLibraryService must declare android:foregroundServiceType=\"mediaPlayback\"",
            "mediaPlayback",
            libraryEl.getAttribute("android:foregroundServiceType"),
        )

        val actionNames = mutableSetOf<String>()
        val actions = libraryEl.getElementsByTagName("action")
        for (i in 0 until actions.length) {
            val actionEl = actions.item(i) as? Element ?: continue
            actionNames += actionEl.getAttribute("android:name")
        }
        assertTrue(
            "ParcelAudioMediaLibraryService must keep MediaLibraryService intent filter",
            "androidx.media3.session.MediaLibraryService" in actionNames,
        )
        assertTrue(
            "ParcelAudioMediaLibraryService must keep MediaBrowserService intent filter",
            "android.media.browse.MediaBrowserService" in actionNames,
        )
        assertTrue(
            "ParcelAudioMediaLibraryService must keep MEDIA_PLAY_FROM_SEARCH intent filter",
            "android.media.action.MEDIA_PLAY_FROM_SEARCH" in actionNames,
        )
    }

    @Test
    fun boundMediaLibraryServiceSuppressesMedia3ForegroundPromotionAndDefaultNotification() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        val shadowApp = shadowOf(app)
        while (shadowApp.nextStartedService != null) {
            // drain
        }

        val serviceController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
            .create()
            .bind()
        try {
            val service = serviceController.get()
            val controllerInfo = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                "com.google.android.projection.gearhead",
                0,
                0,
                1,
                1,
                false,
                Bundle.EMPTY,
            )
            val session = service.onGetSession(controllerInfo)
            assertNotNull("Expected authoritative MediaLibrarySession from onGetSession", session)
            val librarySession = session!!
            assertEquals(ParcelAudioMediaSessionController.SESSION_ID, librarySession.id)
            service.addSession(librarySession)

            val bridgePlayer = librarySession.player as ParcelAudioBridgePlayer
            bridgePlayer.updatePlaybackState(
                isActive = true,
                isPlaying = true,
                metadata = MediaMetadata.Builder().setTitle("Club Neon Live").build(),
            )
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(Player.STATE_READY, bridgePlayer.playbackState)
            assertTrue(bridgePlayer.playWhenReady)

            // Bound-only notification updates remain silent so ViewerService owns MEDIA_NOTIFICATION_ID = 4.
            service.onUpdateNotification(librarySession, false)
            shadowOf(Looper.getMainLooper()).idle()

            assertNull(
                "Bound-only onUpdateNotification(false) must never promote to foreground",
                shadowOf(service).lastForegroundNotification,
            )
            assertNull(
                "ParcelAudioMediaLibraryService must not post Media3 default notification ID 1001",
                shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
            )
            assertTrue(
                "ParcelAudioMediaLibraryService must not post any notifications on bound-only updates",
                shadowOf(nm).allNotifications.isEmpty(),
            )
            assertNull(
                "ParcelAudioMediaLibraryService must not invoke startForegroundService/startService",
                shadowApp.nextStartedService,
            )
        } finally {
            val _ = serviceController.unbind().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            nm.cancelAll()
        }
    }

    @Test
    fun onUpdateNotificationWithForegroundRequiredPromotesTransientlyAndPreservesViewerNotification() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()

        val serviceController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
            .create()
            .bind()
        try {
            val service = serviceController.get()
            val controllerInfo = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                "com.google.android.projection.gearhead",
                0,
                0,
                1,
                1,
                false,
                Bundle.EMPTY,
            )
            val librarySession = service.onGetSession(controllerInfo)!!
            service.addSession(librarySession)
            val bridgePlayer = librarySession.player as ParcelAudioBridgePlayer
            bridgePlayer.updatePlaybackState(
                isActive = true,
                isPlaying = true,
                metadata = MediaMetadata.Builder().setTitle("Club Neon Live").build(),
            )
            shadowOf(Looper.getMainLooper()).idle()

            ViewerService.syncMediaNotification(
                context = app,
                mediaSession = librarySession,
                metadata = ParcelMediaDisplayMetadata(title = "Club Neon Live", artist = "Neon FM", subtitle = null),
                isPlaying = true,
                masterMuted = false,
            )
            assertNotNull(
                "Precondition: ViewerService MEDIA_NOTIFICATION_ID = 4 should be active",
                shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )

            service.onUpdateNotification(librarySession, true)
            shadowOf(Looper.getMainLooper()).idle()

            val shadowService = shadowOf(service)
            val foregroundNotification = service.lastTransientForegroundNotification
            assertNotNull(
                "onUpdateNotification(session, true) must promote transiently to foreground",
                foregroundNotification,
            )
            assertEquals(
                "Transient foreground notification must use ViewerService.MEDIA_CHANNEL",
                ViewerService.MEDIA_CHANNEL,
                foregroundNotification!!.channelId,
            )
            assertEquals(
                "Transient foreground notification must use dedicated TRANSIENT_MEDIA_NOTIFICATION_ID",
                ParcelAudioMediaLibraryService.TRANSIENT_MEDIA_NOTIFICATION_ID,
                service.lastTransientForegroundNotificationId,
            )
            assertNotEquals(
                "Transient notification ID must be distinct from ViewerService.MEDIA_NOTIFICATION_ID",
                ViewerService.MEDIA_NOTIFICATION_ID,
                service.lastTransientForegroundNotificationId,
            )
            assertEquals(
                "Transient foreground promotion must use FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK",
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                service.lastTransientForegroundServiceType,
            )
            assertTrue(
                "Transient foreground state must be released after handoff",
                shadowService.isForegroundStopped,
            )
            assertNull(
                "STOP_FOREGROUND_REMOVE must clear the transient foreground notification",
                shadowService.lastForegroundNotification,
            )
            assertNotNull(
                "ViewerService MEDIA_NOTIFICATION_ID = 4 must remain intact after transient handoff",
                shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )
            assertNull(
                "Media3 default notification ID 1001 must never be posted",
                shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
            )
        } finally {
            val _ = serviceController.unbind().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            nm.cancelAll()
        }
    }

    @Test
    fun startForegroundServiceAndOnStartCommandPromoteTransientlyAndStopSelfWithoutViewerHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        val startIntent = Intent(app, ParcelAudioMediaLibraryService::class.java)
        val startedComponent = app.startForegroundService(startIntent)
        assertNotNull("Expected startForegroundService to resolve component", startedComponent)
        val queuedIntent = shadowOf(app).nextStartedService
        assertNotNull("Expected startForegroundService intent to be queued", queuedIntent)

        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java, queuedIntent)
            .create()
        try {
            val service = controller.get()
            val startResult = service.onStartCommand(queuedIntent, 0, 42)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(Service.START_NOT_STICKY, startResult)
            val shadowService = shadowOf(service)
            val foregroundNotification = service.lastTransientForegroundNotification
            assertNotNull(
                "onStartCommand must call startForeground immediately",
                foregroundNotification,
            )
            assertEquals(ViewerService.MEDIA_CHANNEL, foregroundNotification!!.channelId)
            assertEquals(
                ParcelAudioMediaLibraryService.TRANSIENT_MEDIA_NOTIFICATION_ID,
                service.lastTransientForegroundNotificationId,
            )
            assertEquals(
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                service.lastTransientForegroundServiceType,
            )
            assertTrue(
                "onStartCommand must release foreground state before returning",
                shadowService.isForegroundStopped,
            )
            assertNull(
                "STOP_FOREGROUND_REMOVE must clear the transient foreground notification",
                shadowService.lastForegroundNotification,
            )
            assertTrue(
                "onStartCommand must call stopSelf(startId) so the service does not linger",
                shadowService.isStoppedBySelf,
            )
            assertNull(
                "Cold-start foreground intent must not construct ViewerHost or trigger offline login",
                app.hostOrNull,
            )
            assertNull(
                "Media3 default notification ID 1001 must never be posted",
                shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
            )
        } finally {
            val _ = controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            nm.cancelAll()
        }
    }

    @Test
    fun onStartCommandRoutesMediaButtonAndPlayFromSearchThenReleasesForeground() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        // 1. Cold-start ACTION_MEDIA_BUTTON and MEDIA_PLAY_FROM_SEARCH must never construct ViewerHost.
        val coldController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
        try {
            val service = coldController.get()
            val mediaButtonIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
            }
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(mediaButtonIntent, 0, 1))
            assertNull("Cold-start ACTION_MEDIA_BUTTON must not construct ViewerHost", app.hostOrNull)

            val searchIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                putExtra(SearchManager.QUERY, "Synthwave")
            }
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(searchIntent, 0, 2))
            assertNull("Cold-start MEDIA_PLAY_FROM_SEARCH must not construct ViewerHost", app.hostOrNull)

            val shadowService = shadowOf(service)
            assertNotNull(service.lastTransientForegroundNotification)
            assertEquals(
                ParcelAudioMediaLibraryService.TRANSIENT_MEDIA_NOTIFICATION_ID,
                service.lastTransientForegroundNotificationId,
            )
            assertEquals(
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                service.lastTransientForegroundServiceType,
            )
            assertTrue(shadowService.isForegroundStopped)
            assertNull(shadowService.lastForegroundNotification)
            assertTrue(shadowService.isStoppedBySelf)
        } finally {
            val _ = coldController.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }

        // 2. Warm host: MEDIA_PLAY_FROM_SEARCH routes matching bookmark cleanly without disturbing MEDIA_NOTIFICATION_ID = 4.
        val warmHost = app.host
        val _ = requireNotNull(
            warmHost.parcelAudio.addBookmark(
                label = "Nightdrive Synthwave",
                url = "https://warm.example/synthwave.mp3",
            ),
        )

        val warmController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
        try {
            val service = warmController.get()
            val librarySession = service.librarySession!!
            ViewerService.syncMediaNotification(
                context = app,
                mediaSession = librarySession,
                metadata = ParcelMediaDisplayMetadata(title = "Existing Stream", artist = "Radio", subtitle = null),
                isPlaying = true,
                masterMuted = false,
            )
            val searchIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                putExtra(SearchManager.QUERY, "Nightdrive")
            }
            assertNotNull(
                "Precondition: ViewerService MEDIA_NOTIFICATION_ID = 4 should be active",
                shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )
            val result = service.onStartCommand(searchIntent, 0, 11)
            // Check the synchronous foreground handoff before draining the real host's
            // playback-state observer. The latter owns ID 4 and may legitimately cancel
            // the synthetic notification while the selected bookmark is not yet active.
            assertEquals(
                ParcelAudioMediaLibraryService.TRANSIENT_MEDIA_NOTIFICATION_ID,
                service.lastTransientForegroundNotificationId,
            )
            assertNotNull(
                "Transient stopForeground must not cancel ViewerService.MEDIA_NOTIFICATION_ID = 4",
                shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(Service.START_NOT_STICKY, result)
            assertEquals(
                "Warm MEDIA_PLAY_FROM_SEARCH should route matching bookmark through ParcelAudioAutoCommandRouter",
                "https://warm.example/synthwave.mp3",
                warmHost.parcelAudio.browseStateSnapshot().customMusicUrl,
            )
            val shadowService = shadowOf(service)
            assertNotNull(service.lastTransientForegroundNotification)
            assertTrue(shadowService.isForegroundStopped)
            assertNull(shadowService.lastForegroundNotification)
            assertTrue(shadowService.isStoppedBySelf)
            assertNull(
                "Media3 default notification ID 1001 must never be posted",
                shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
            )
        } finally {
            warmHost.parcelAudio.stopFromMediaControls()
            val _ = warmController.destroy()
            warmHost.parcelAudio.release()
            shadowOf(Looper.getMainLooper()).idle()
            nm.cancelAll()
        }
    }

    @Test
    fun onStartCommandHandlesForegroundPromotionExceptionsWithoutCrashingOrStoppingForeground() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        val failures: List<Pair<String, RuntimeException>> = listOf(
            "ForegroundServiceStartNotAllowedException" to ForegroundServiceStartNotAllowedException(
                "Background mediaPlayback FGS start not allowed",
            ),
            "IllegalStateException" to IllegalStateException("Foreground service start failed"),
            "SecurityException" to SecurityException("Missing FOREGROUND_SERVICE_MEDIA_PLAYBACK permission"),
        )

        for ((label, failure) in failures) {
            nm.cancelAll()
            val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
            try {
                val service = controller.get()
                val librarySession = service.librarySession!!
                ViewerService.syncMediaNotification(
                    context = app,
                    mediaSession = librarySession,
                    metadata = ParcelMediaDisplayMetadata(title = "Existing Stream", artist = "Radio", subtitle = null),
                    isPlaying = true,
                    masterMuted = false,
                )
                assertNotNull(
                    "$label precondition: ViewerService MEDIA_NOTIFICATION_ID = 4 should be active",
                    shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
                )

                service.startForegroundCompat = { _, _, _ -> throw failure }

                val startResult = service.onStartCommand(Intent(app, ParcelAudioMediaLibraryService::class.java), 0, 77)
                shadowOf(Looper.getMainLooper()).idle()

                val shadowService = shadowOf(service)
                assertEquals("$label: onStartCommand must return START_NOT_STICKY", Service.START_NOT_STICKY, startResult)
                assertNull(
                    "$label: failed promotion must not record lastTransientForegroundNotification",
                    service.lastTransientForegroundNotification,
                )
                assertEquals(
                    "$label: failed promotion must not record lastTransientForegroundNotificationId",
                    0,
                    service.lastTransientForegroundNotificationId,
                )
                assertEquals(
                    "$label: failed promotion must not record lastTransientForegroundServiceType",
                    0,
                    service.lastTransientForegroundServiceType,
                )
                assertFalse(
                    "$label: stopForeground must be skipped when promotion fails",
                    shadowService.isForegroundStopped,
                )
                assertTrue(
                    "$label: stopSelf(startId) must still run when promotion fails",
                    shadowService.isStoppedBySelf,
                )
                assertNotNull(
                    "$label: ViewerService MEDIA_NOTIFICATION_ID = 4 must stay active",
                    shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
                )
                assertNull(
                    "$label: Media3 default notification ID 1001 must never be posted",
                    shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
                )
            } finally {
                val _ = controller.destroy()
                shadowOf(Looper.getMainLooper()).idle()
                nm.cancelAll()
            }
        }
    }

    @Test
    fun onUpdateNotificationHandlesForegroundPromotionExceptionsWithoutCrashingOrStoppingForeground() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        val failures: List<Pair<String, RuntimeException>> = listOf(
            "ForegroundServiceStartNotAllowedException" to ForegroundServiceStartNotAllowedException(
                "Background mediaPlayback FGS start not allowed",
            ),
            "IllegalStateException" to IllegalStateException("Foreground service start failed"),
            "SecurityException" to SecurityException("Missing FOREGROUND_SERVICE_MEDIA_PLAYBACK permission"),
        )

        for ((label, failure) in failures) {
            nm.cancelAll()
            val serviceController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
                .create()
                .bind()
            try {
                val service = serviceController.get()
                val librarySession = service.librarySession!!
                ViewerService.syncMediaNotification(
                    context = app,
                    mediaSession = librarySession,
                    metadata = ParcelMediaDisplayMetadata(title = "Club Neon Live", artist = "Neon FM", subtitle = null),
                    isPlaying = true,
                    masterMuted = false,
                )
                assertNotNull(
                    "$label precondition: ViewerService MEDIA_NOTIFICATION_ID = 4 should be active",
                    shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
                )

                service.startForegroundCompat = { _, _, _ -> throw failure }

                service.onUpdateNotification(librarySession, true)
                shadowOf(Looper.getMainLooper()).idle()

                val shadowService = shadowOf(service)
                assertNull(
                    "$label: failed promotion must not record lastTransientForegroundNotification",
                    service.lastTransientForegroundNotification,
                )
                assertEquals(
                    "$label: failed promotion must not record lastTransientForegroundNotificationId",
                    0,
                    service.lastTransientForegroundNotificationId,
                )
                assertEquals(
                    "$label: failed promotion must not record lastTransientForegroundServiceType",
                    0,
                    service.lastTransientForegroundServiceType,
                )
                assertFalse(
                    "$label: stopForeground must be skipped when promotion fails",
                    shadowService.isForegroundStopped,
                )
                assertNotNull(
                    "$label: ViewerService MEDIA_NOTIFICATION_ID = 4 must stay active",
                    shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
                )
                assertNull(
                    "$label: Media3 default notification ID 1001 must never be posted",
                    shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
                )
            } finally {
                val _ = serviceController.unbind().destroy()
                shadowOf(Looper.getMainLooper()).idle()
                nm.cancelAll()
            }
        }
    }

    @Test
    fun activePlaybackWithBoundLibraryServicePostsSingleViewerServiceNotificationEvenWhenViewerServiceNotRunning() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        val shadowApp = shadowOf(app)
        while (shadowApp.nextStartedService != null) {
            // drain
        }
        ViewerService.isRunning = false
        ViewerService.activeInstance = null

        val serviceController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
            .create()
            .bind()
        try {
            val service = serviceController.get()
            val controllerInfo = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                "com.android.systemui",
                0,
                0,
                1,
                1,
                false,
                Bundle.EMPTY,
            )
            val librarySession = service.onGetSession(controllerInfo)!!
            service.addSession(librarySession)
            val bridgePlayer = librarySession.player as ParcelAudioBridgePlayer

            val sessionController = ParcelAudioMediaSessionController(
                sessionFactory = { FakeManagedSession(it) },
                onPlayCommand = {},
                onPauseCommand = {},
                onStopCommand = {},
            )
            sessionController.attachExternalSession(librarySession) { active, isPlaying, metadata, standby ->
                bridgePlayer.updatePlaybackState(
                    isActive = active,
                    isPlaying = isPlaying,
                    metadata = metadata,
                    standby = standby,
                )
            }

            fun publishNotification(masterMuted: Boolean = false) {
                val state = sessionController.notificationState.value
                ViewerService.syncMediaNotification(
                    context = app,
                    mediaSession = if (state.active) state.mediaSession else null,
                    metadata = state.metadata,
                    isPlaying = state.isPlaying,
                    masterMuted = masterMuted,
                )
            }

            val stubPlayer = createStubPlayer()
            sessionController.sync(
                player = stubPlayer,
                active = true,
                meta = StreamMeta(nowPlaying = "Offline Bookmark Track", station = "SomaFM"),
                parcelName = null,
                regionName = null,
                fallbackTitle = "Parcel audio",
                isPlaying = true,
            )
            shadowOf(Looper.getMainLooper()).idle()
            publishNotification()

            assertEquals(1, shadowOf(nm).allNotifications.size)
            assertNotNull(
                "ViewerService must post MEDIA_NOTIFICATION_ID = 4",
                shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )
            assertNull(
                "Media3 default notification ID 1001 must never be posted",
                shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
            )
            assertNull(
                "Bound MediaLibraryService must stay non-foreground during offline playback",
                shadowOf(service).lastForegroundNotification,
            )
            assertNull(
                "Offline playback must not trigger unguarded background startForegroundService",
                shadowApp.nextStartedService,
            )

            // Updating metadata / pause state updates MEDIA_NOTIFICATION_ID in place without duplicates.
            sessionController.sync(
                player = stubPlayer,
                active = true,
                meta = StreamMeta(nowPlaying = "Track 2", station = "SomaFM"),
                parcelName = null,
                regionName = null,
                fallbackTitle = "Parcel audio",
                isPlaying = false,
            )
            shadowOf(Looper.getMainLooper()).idle()
            publishNotification()
            assertEquals(1, shadowOf(nm).allNotifications.size)
            assertNotNull(shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID))

            // Muting cancels MEDIA_NOTIFICATION_ID.
            publishNotification(masterMuted = true)
            assertTrue(shadowOf(nm).allNotifications.isEmpty())

            // Re-posting then stopping cancels MEDIA_NOTIFICATION_ID cleanly.
            publishNotification(masterMuted = false)
            assertEquals(1, shadowOf(nm).allNotifications.size)
            sessionController.sync(
                player = stubPlayer,
                active = false,
                meta = StreamMeta(),
                parcelName = null,
                regionName = null,
                fallbackTitle = "Parcel audio",
                isPlaying = false,
            )
            shadowOf(Looper.getMainLooper()).idle()
            publishNotification(masterMuted = false)
            assertTrue(shadowOf(nm).allNotifications.isEmpty())
            assertEquals(Player.STATE_IDLE, bridgePlayer.playbackState)
            assertFalse(bridgePlayer.playWhenReady)
        } finally {
            val _ = serviceController.unbind().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            nm.cancelAll()
        }
    }

    @Test
    fun viewerServiceMediaPlaybackTimeoutWithBoundLibraryServiceStopsAudioAndClearsAllMediaNotifications() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()

        val libraryController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
            .create()
            .bind()
        val viewerStartIntent = Intent(app, ViewerService::class.java).apply {
            putExtra(ViewerService.EXTRA_ACTIVE_SESSION, true)
            putExtra(ViewerService.EXTRA_MEDIA_ACTIVE, true)
            putExtra(ViewerService.EXTRA_FOREGROUND_ELIGIBLE, true)
            putExtra(ViewerService.EXTRA_STATUS, "Connected")
            putExtra(ViewerService.EXTRA_NOW_PLAYING, "Club Neon")
        }
        val viewerController = Robolectric.buildService(ViewerService::class.java, viewerStartIntent)
            .create()
            .startCommand(0, 7)
        try {
            val libraryService = libraryController.get()
            val viewerService = viewerController.get()
            val controllerInfo = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                "com.google.android.projection.gearhead",
                0,
                0,
                1,
                1,
                false,
                Bundle.EMPTY,
            )
            val librarySession = libraryService.onGetSession(controllerInfo)!!
            libraryService.addSession(librarySession)
            val bridgePlayer = librarySession.player as ParcelAudioBridgePlayer
            bridgePlayer.updatePlaybackState(
                isActive = true,
                isPlaying = true,
                metadata = MediaMetadata.Builder().setTitle("Club Neon").build(),
            )

            ViewerService.syncMediaNotification(
                context = app,
                mediaSession = librarySession,
                metadata = ParcelMediaDisplayMetadata(title = "Club Neon", artist = "Neon FM", subtitle = null),
                isPlaying = true,
                masterMuted = false,
            )
            shadowOf(Looper.getMainLooper()).idle()

            assertNotNull(
                "Precondition: MEDIA_NOTIFICATION_ID = 4 should be active",
                shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )
            assertNull(
                "Precondition: Media3 default notification must not be posted",
                shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
            )

            viewerService.onTimeout(7, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(
                "ViewerService must demote FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK on timeout",
                0,
                viewerService.currentFgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
            assertTrue(
                "ViewerHost.onForegroundServiceTimeout must record mediaPlayback timeout",
                (host.timedOutForegroundServiceTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0,
            )
            assertNull(
                "MEDIA_NOTIFICATION_ID = 4 must be cancelled after mediaPlayback timeout",
                shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )
            assertNull(
                "No Media3 default notification may remain after mediaPlayback timeout",
                shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
            )
            assertNull(
                "ParcelAudioMediaLibraryService must remain non-foreground after timeout",
                shadowOf(libraryService).lastForegroundNotification,
            )
        } finally {
            val _ = viewerController.destroy()
            val _ = libraryController.unbind().destroy()
            host.clearForegroundServiceTimeoutState()
            ViewerService.isRunning = false
            ViewerService.activeInstance = null
            shadowOf(Looper.getMainLooper()).idle()
            nm.cancelAll()
        }
    }

    @Test
    fun commuteBriefingSearchAndPrivacyShieldSubtitleRespectPolicy() {
        val normalSnapshot = ParcelAudioBrowseSnapshot(
            connected = true,
            parcelName = "Club Neon",
            regionName = "CyberCity",
            parcelMusicUrl = "https://radio.example/club.mp3",
            parcelMediaUrl = null,
            customMusicUrl = "",
            musicMeta = StreamMeta(),
            mediaMeta = StreamMeta(),
            hideLocation = false,
            masterMuted = false,
            meteredBlocked = false,
            isMusicPlaying = false,
            isMediaPlaying = false,
            briefingDigestCount = 3,
            briefingPlaying = false,
            briefingActiveSubtitle = null,
            privacyShieldActive = false,
        )

        val normalBriefing = ParcelAudioBrowseTree.itemFor(
            ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING,
            normalSnapshot,
        )
        assertNotNull(normalBriefing)
        assertEquals("Spoken Briefing", normalBriefing!!.mediaMetadata.title?.toString())
        assertEquals("3 unread summaries ready · Privacy Shield off", normalBriefing.mediaMetadata.subtitle?.toString())

        val searchResults = ParcelAudioBrowseTree.searchItems("briefing", normalSnapshot)
        assertEquals(listOf(ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING), searchResults.map { it.mediaId })

        val privacySnapshot = normalSnapshot.copy(
            privacyShieldActive = true,
            hideLocation = true,
            briefingPlaying = true,
            briefingActiveSubtitle = "Reading unread IM digest",
        )
        val privacyBriefing = ParcelAudioBrowseTree.itemFor(
            ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING,
            privacySnapshot,
        )
        assertNotNull(privacyBriefing)
        assertEquals(
            "Privacy Shield active · Redacted briefing",
            privacyBriefing!!.mediaMetadata.subtitle?.toString(),
        )
    }

    @Test
    fun commuteBriefingSubtitleUsesLocalizedPluralsForRussianArabicEmptyAndDefaultLabels() {
        val baseSnapshot = ParcelAudioBrowseSnapshot(
            connected = true,
            parcelName = "Club Neon",
            regionName = "CyberCity",
            parcelMusicUrl = null,
            parcelMediaUrl = null,
            customMusicUrl = "",
            musicMeta = StreamMeta(),
            mediaMeta = StreamMeta(),
            hideLocation = false,
            masterMuted = false,
            meteredBlocked = false,
            isMusicPlaying = false,
            isMediaPlaying = false,
            briefingDigestCount = 0,
            briefingPlaying = false,
            briefingActiveSubtitle = null,
            privacyShieldActive = false,
        )

        // Default pure-JVM labels stay deterministic without an Android Context.
        val defaultLabels = ParcelAudioBrowseLabels()
        assertEquals(
            "No unread summaries · Privacy Shield off",
            defaultLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 0)),
        )
        assertEquals(
            "1 unread summary ready · Privacy Shield off",
            defaultLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 1)),
        )
        assertEquals(
            "3 unread summaries ready · Privacy Shield off",
            defaultLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 3)),
        )

        val appContext = ApplicationProvider.getApplicationContext<Context>()
        fun labelsForLocale(languageTag: String): ParcelAudioBrowseLabels {
            val locale = Locale.forLanguageTag(languageTag)
            val config = Configuration(appContext.resources.configuration).apply {
                setLocale(locale)
            }
            return ParcelAudioBrowseLabels.fromContext(appContext.createConfigurationContext(config))
        }

        // Russian CLDR plurals: one (1, 21), few (2), many (5), plus empty (0).
        val ruLabels = labelsForLocale("ru")
        assertEquals(
            "Нет непрочитанных сводок · Щит приватности выкл.",
            ruLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 0)),
        )
        assertEquals(
            "1 непрочитанная сводка готова · Щит приватности выкл.",
            ruLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 1)),
        )
        assertEquals(
            "2 непрочитанные сводки готовы · Щит приватности выкл.",
            ruLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 2)),
        )
        assertEquals(
            "5 непрочитанных сводок готово · Щит приватности выкл.",
            ruLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 5)),
        )
        assertEquals(
            "21 непрочитанная сводка готова · Щит приватности выкл.",
            ruLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 21)),
        )

        // Arabic CLDR plurals: one (1), two (2), few (3), many (11), other (100), plus empty (0).
        val arLocale = Locale.forLanguageTag("ar")
        val arLabels = labelsForLocale("ar")
        val arPrivacyOff = "درع الخصوصية متوقف"
        assertEquals(
            "لا توجد ملخصات غير مقروءة · $arPrivacyOff",
            arLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 0)),
        )
        assertEquals(
            String.format(arLocale, "ملخص واحد غير مقروء جاهز (%1\$d) · %2\$s", 1, arPrivacyOff),
            arLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 1)),
        )
        assertEquals(
            String.format(arLocale, "ملخصان غير مقروءين جاهزان (%1\$d) · %2\$s", 2, arPrivacyOff),
            arLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 2)),
        )
        assertEquals(
            String.format(arLocale, "%1\$d ملخصات غير مقروءة جاهزة · %2\$s", 3, arPrivacyOff),
            arLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 3)),
        )
        assertEquals(
            String.format(arLocale, "%1\$d ملخصًا غير مقروء جاهز · %2\$s", 11, arPrivacyOff),
            arLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 11)),
        )
        assertEquals(
            String.format(arLocale, "%1\$d ملخص غير مقروء جاهز · %2\$s", 100, arPrivacyOff),
            arLabels.formatCommuteBriefingSubtitle(baseSnapshot.copy(briefingDigestCount = 100)),
        )
    }

    @Test
    fun autoCommandRouterAllowsOfflineBriefingWhenMeteredBlockedAndRespectsMasterMute() {
        var masterMuted = false
        var meteredBlocked = true
        var briefingActive = false
        val events = mutableListOf<String>()

        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { masterMuted },
            isMeteredBlocked = { meteredBlocked },
            isBriefingActive = { briefingActive },
            onPlayDefault = { events += "default" },
            onPlayParcelMusic = {
                events += "music"
                true
            },
            onPlayParcelMedia = {
                events += "media"
                true
            },
            onPlayCustomStream = {
                events += "custom"
                true
            },
            onPlayCommuteBriefing = {
                briefingActive = true
                events += "briefing_play"
                true
            },
            onPauseBriefing = {
                events += "briefing_pause"
            },
            onStopBriefing = {
                briefingActive = false
                events += "briefing_stop"
            },
            onPause = { events += "radio_pause" },
            onStop = { events += "radio_stop" },
        )

        // Metered Data Saver blocks radio streams, but allows offline on-device TTS briefing.
        assertFalse(router.canStartPlayback())
        assertTrue(router.canStartBriefingPlayback())
        assertFalse(router.selectAndPlay(ParcelAudioBrowseTree.MEDIA_ID_PARCEL_MUSIC))
        assertTrue(router.selectAndPlay(ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING))

        // While briefing is active, pause/stop control only the briefing without stopping radio.
        router.pause()
        router.stop()
        assertEquals(listOf("briefing_play", "briefing_pause", "briefing_stop"), events)

        // Master mute blocks briefing start too.
        masterMuted = true
        assertFalse(router.canStartBriefingPlayback())
        assertFalse(router.selectAndPlay(ParcelAudioBrowseTree.MEDIA_ID_COMMUTE_BRIEFING))
    }

    @Test
    fun bridgePlayerOverlaysBriefingMetadataAndRestoresRadioMetadataOnStop() {
        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { false },
            isMeteredBlocked = { false },
            onPlayDefault = {},
            onPlayParcelMusic = { true },
            onPlayParcelMedia = { true },
            onPlayCustomStream = { true },
            onPause = {},
            onStop = {},
        )
        val bridgePlayer = ParcelAudioBridgePlayer(
            looper = Looper.getMainLooper(),
            router = router,
        )
        try {
            val radioMeta = MediaMetadata.Builder()
                .setTitle("Neon FM")
                .setArtist("DJ Synth")
                .build()
            bridgePlayer.updatePlaybackState(
                isActive = true,
                isPlaying = true,
                metadata = radioMeta,
            )
            assertEquals("Neon FM", bridgePlayer.mediaMetadata.title?.toString())
            assertTrue(bridgePlayer.playWhenReady)

            val briefingMeta = MediaMetadata.Builder()
                .setTitle("Spoken Briefing")
                .setSubtitle("Reading unread group digest")
                .build()
            bridgePlayer.updateBriefingState(
                isActive = true,
                isPlaying = true,
                metadata = briefingMeta,
            )
            assertEquals("Spoken Briefing", bridgePlayer.mediaMetadata.title?.toString())
            assertEquals("Reading unread group digest", bridgePlayer.mediaMetadata.subtitle?.toString())
            assertTrue(bridgePlayer.playWhenReady)

            // Stopping the briefing restores underlying parcel radio metadata seamlessly.
            bridgePlayer.updateBriefingState(
                isActive = false,
                isPlaying = false,
                metadata = MediaMetadata.EMPTY,
            )
            assertEquals("Neon FM", bridgePlayer.mediaMetadata.title?.toString())
            assertEquals("DJ Synth", bridgePlayer.mediaMetadata.artist?.toString())
            assertTrue(bridgePlayer.playWhenReady)
        } finally {
            bridgePlayer.release()
        }
    }

    @Test
    fun libraryAndStandaloneMediaSessionCallbacksInterceptHeadsetHookPttAndPassThroughOtherKeys() {
        val libraryController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
            .create()
        val libraryService = libraryController.get()
        val router = HardwarePttKeyRouter()
        val voiceScope = CoroutineScope(SupervisorJob())
        val voice = VoiceController(UrlConnectionHttp(), voiceScope) { emptyMap() }
        voice.setPttEnabled(true)
        voice.setPttToggleMode(false)
        // Simulate connected spatial voice state via VoiceController's internal/testable state.
        val stateField = VoiceController::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<VoiceSessionState>
        stateFlow.value = VoiceSessionState.CONNECTED
        val spatialField = VoiceController::class.java.getDeclaredField("_isSpatialChannel")
        spatialField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val spatialFlow = spatialField.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<Boolean>
        spatialFlow.value = true

        var currentBinding = HardwarePttBinding.HEADSET_HOOK
        val handlerCalls = AtomicInteger(0)
        val handler: (Intent) -> Boolean = { intent ->
            handlerCalls.incrementAndGet()
            dispatchHardwarePttMediaButtonEvent(
                mediaButtonIntent = intent,
                router = router,
                binding = currentBinding,
                voice = voice,
            )
        }
        libraryService.mediaButtonHandler = handler

        val bluetoothController = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            "com.android.bluetooth",
            1002,
            Process.BLUETOOTH_UID,
            1,
            1,
            true,
            Bundle.EMPTY,
        )
        val systemController = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            "android",
            1000,
            Process.SYSTEM_UID,
            1,
            1,
            true,
            Bundle.EMPTY,
        )
        val selfController = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            "app.linkpoint.viewer",
            Process.myPid(),
            Process.myUid(),
            1,
            1,
            true,
            Bundle.EMPTY,
        )
        val untrustedController = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            "com.evil.thirdparty",
            4321,
            Process.FIRST_APPLICATION_UID + 123,
            1,
            1,
            false,
            Bundle.EMPTY,
        )
        val librarySession = libraryService.onGetSession(bluetoothController)!!
        val libraryCallback = libraryService.libraryCallback!!
        val standaloneCallback = ParcelAudioMediaSessionCallback(handler)

        try {
            val hookDown = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
                Intent.EXTRA_KEY_EVENT,
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK),
            )
            val hookUp = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
                Intent.EXTRA_KEY_EVENT,
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK),
            )
            val playPauseDown = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
                Intent.EXTRA_KEY_EVENT,
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
            )

            // Caller trust validator accepts system, Bluetooth, and self callers, and rejects untrusted third-party apps.
            assertTrue(isTrustedHeadsetPttMediaButtonCaller(librarySession, bluetoothController))
            assertTrue(isTrustedHeadsetPttMediaButtonCaller(librarySession, systemController))
            assertTrue(isTrustedHeadsetPttMediaButtonCaller(librarySession, selfController))
            assertFalse(isTrustedHeadsetPttMediaButtonCaller(librarySession, untrustedController))

            // Untrusted third-party caller cannot open or toggle the microphone through either callback.
            assertFalse(libraryCallback.onMediaButtonEvent(librarySession, untrustedController, hookDown))
            assertFalse(standaloneCallback.onMediaButtonEvent(librarySession, untrustedController, hookDown))
            assertFalse(voice.pttActive.value)
            assertEquals(0, handlerCalls.get())

            // Hold mode via LibraryCallback with trusted Bluetooth caller: DOWN opens mic, UP closes mic.
            assertTrue(libraryCallback.onMediaButtonEvent(librarySession, bluetoothController, hookDown))
            assertTrue(voice.pttActive.value)
            assertTrue(libraryCallback.onMediaButtonEvent(librarySession, bluetoothController, hookUp))
            assertFalse(voice.pttActive.value)

            // Trusted system and self callers are also permitted.
            assertTrue(libraryCallback.onMediaButtonEvent(librarySession, systemController, hookDown))
            assertTrue(voice.pttActive.value)
            assertTrue(standaloneCallback.onMediaButtonEvent(librarySession, selfController, hookUp))
            assertFalse(voice.pttActive.value)

            // Toggle mode via standalone ParcelAudioMediaSessionCallback (including ACTION_UP-only Bluetooth tap).
            voice.setPttToggleMode(true)
            assertTrue(standaloneCallback.onMediaButtonEvent(librarySession, bluetoothController, hookUp))
            assertTrue(voice.pttActive.value)
            // Untrusted caller still cannot toggle mic closed or open in toggle mode.
            assertFalse(libraryCallback.onMediaButtonEvent(librarySession, untrustedController, hookUp))
            assertFalse(standaloneCallback.onMediaButtonEvent(librarySession, untrustedController, hookUp))
            assertTrue(voice.pttActive.value)
            assertTrue(standaloneCallback.onMediaButtonEvent(librarySession, bluetoothController, hookUp))
            assertFalse(voice.pttActive.value)

            // Non-hook media button (KEYCODE_MEDIA_PLAY_PAUSE) passes through without toggling PTT.
            assertFalse(handler(playPauseDown))
            assertFalse(voice.pttActive.value)

            // Unbound (OFF) passes through KEYCODE_HEADSETHOOK without toggling PTT.
            currentBinding = HardwarePttBinding.OFF
            assertFalse(handler(hookDown))
            assertFalse(voice.pttActive.value)
        } finally {
            voiceScope.cancel()
            val _ = libraryController.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun onStartCommandNeverActivatesPttAndRoutesStandardMediaButtons() {
        val libraryController = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java)
            .create()
        val libraryService = libraryController.get()
        val pttRouter = HardwarePttKeyRouter()
        val voiceScope = CoroutineScope(SupervisorJob())
        val voice = VoiceController(UrlConnectionHttp(), voiceScope) { emptyMap() }
        voice.setPttEnabled(true)
        voice.setPttToggleMode(false)
        val stateField = VoiceController::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<VoiceSessionState>
        stateFlow.value = VoiceSessionState.CONNECTED
        val spatialField = VoiceController::class.java.getDeclaredField("_isSpatialChannel")
        spatialField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val spatialFlow = spatialField.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<Boolean>
        spatialFlow.value = true

        val playbackEvents = mutableListOf<String>()
        val testCommandRouter = ParcelAudioAutoCommandRouter(
            isMasterMuted = { false },
            isMeteredBlocked = { false },
            onPlayDefault = { playbackEvents += "play" },
            onPlayParcelMusic = {
                playbackEvents += "play_music"
                true
            },
            onPlayParcelMedia = {
                playbackEvents += "play_media"
                true
            },
            onPlayCustomStream = {
                playbackEvents += "play_custom"
                true
            },
            onPause = { playbackEvents += "pause" },
            onStop = { playbackEvents += "stop" },
        )
        val routerField = ParcelAudioMediaLibraryService::class.java.getDeclaredField("commandRouter")
        routerField.isAccessible = true
        routerField.set(libraryService, testCommandRouter)

        val pttHandlerCalls = AtomicInteger(0)
        libraryService.mediaButtonHandler = { intent ->
            pttHandlerCalls.incrementAndGet()
            dispatchHardwarePttMediaButtonEvent(
                mediaButtonIntent = intent,
                router = pttRouter,
                binding = HardwarePttBinding.HEADSET_HOOK,
                voice = voice,
            )
        }
        val bridgePlayer = libraryService.bridgePlayer!!
        bridgePlayer.updatePlaybackState(
            isActive = true,
            isPlaying = true,
            metadata = MediaMetadata.Builder().setTitle("Club Neon").build(),
        )
        shadowOf(Looper.getMainLooper()).idle()

        try {
            fun mediaButtonIntent(action: Int, keyCode: Int): Intent = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
                Intent.EXTRA_KEY_EVENT,
                KeyEvent(action, keyCode),
            )

            // 1. Hold mode: onStartCommand must never invoke PTT handler or open the microphone.
            assertEquals(
                Service.START_NOT_STICKY,
                libraryService.onStartCommand(
                    mediaButtonIntent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK),
                    0,
                    1,
                ),
            )
            assertFalse(voice.pttActive.value)
            assertEquals(
                Service.START_NOT_STICKY,
                libraryService.onStartCommand(
                    mediaButtonIntent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK),
                    0,
                    2,
                ),
            )
            assertFalse(voice.pttActive.value)
            assertEquals(0, pttHandlerCalls.get())

            // 2. Toggle mode: ACTION_UP-only Bluetooth headset taps via onStartCommand never activate PTT.
            voice.setPttToggleMode(true)
            assertEquals(
                Service.START_NOT_STICKY,
                libraryService.onStartCommand(
                    mediaButtonIntent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK),
                    0,
                    3,
                ),
            )
            assertFalse(voice.pttActive.value)
            assertEquals(0, pttHandlerCalls.get())

            // 3. Standard parcel audio playback keys continue routing normally.
            playbackEvents.clear()
            assertEquals(
                Service.START_NOT_STICKY,
                libraryService.onStartCommand(
                    mediaButtonIntent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
                    0,
                    5,
                ),
            )
            assertEquals(
                Service.START_NOT_STICKY,
                libraryService.onStartCommand(
                    mediaButtonIntent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY),
                    0,
                    6,
                ),
            )
            assertEquals(
                Service.START_NOT_STICKY,
                libraryService.onStartCommand(
                    mediaButtonIntent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP),
                    0,
                    7,
                ),
            )
            assertFalse(voice.pttActive.value)
            assertEquals(0, pttHandlerCalls.get())
            assertEquals(listOf("pause", "play", "stop"), playbackEvents)
        } finally {
            voiceScope.cancel()
            val _ = libraryController.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun backgroundHeadsetPttMediaButtonDispatchesHapticCuesWhenEnabled() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val router = HardwarePttKeyRouter()
        val voiceScope = CoroutineScope(SupervisorJob())
        val voice = VoiceController(UrlConnectionHttp(), voiceScope) { emptyMap() }
        voice.setPttEnabled(true)
        voice.setPttToggleMode(false)
        val stateField = VoiceController::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<VoiceSessionState>
        stateFlow.value = VoiceSessionState.CONNECTED
        val spatialField = VoiceController::class.java.getDeclaredField("_isSpatialChannel")
        spatialField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val spatialFlow = spatialField.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<Boolean>
        spatialFlow.value = true

        val recordedCues = mutableListOf<Pair<Boolean, Boolean>>()
        val bridgeClass = app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge::class.java
        val hapticField = bridgeClass.getDeclaredField("performBackgroundPttHapticImpl")
        hapticField.isAccessible = true
        val originalHapticImpl = hapticField.get(app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge)
        hapticField.set(
            app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge,
            { _: Context, isMicOpen: Boolean, enabled: Boolean ->
                if (enabled) {
                    recordedCues += isMicOpen to enabled
                }
            },
        )

        try {
            val hookDown = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
                Intent.EXTRA_KEY_EVENT,
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK),
            )
            val hookUp = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
                Intent.EXTRA_KEY_EVENT,
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK),
            )

            assertTrue(
                dispatchHardwarePttMediaButtonEvent(
                    mediaButtonIntent = hookDown,
                    router = router,
                    binding = HardwarePttBinding.HEADSET_HOOK,
                    voice = voice,
                    context = context,
                    hapticsEnabled = true,
                ),
            )
            assertTrue(
                dispatchHardwarePttMediaButtonEvent(
                    mediaButtonIntent = hookUp,
                    router = router,
                    binding = HardwarePttBinding.HEADSET_HOOK,
                    voice = voice,
                    context = context,
                    hapticsEnabled = true,
                ),
            )
            assertEquals(listOf(true to true, false to true), recordedCues)

            // When haptics are disabled, no haptic cue is emitted.
            recordedCues.clear()
            assertTrue(
                dispatchHardwarePttMediaButtonEvent(
                    mediaButtonIntent = hookDown,
                    router = router,
                    binding = HardwarePttBinding.HEADSET_HOOK,
                    voice = voice,
                    context = context,
                    hapticsEnabled = false,
                ),
            )
            assertTrue(
                dispatchHardwarePttMediaButtonEvent(
                    mediaButtonIntent = hookUp,
                    router = router,
                    binding = HardwarePttBinding.HEADSET_HOOK,
                    voice = voice,
                    context = context,
                    hapticsEnabled = false,
                ),
            )
            assertTrue(recordedCues.isEmpty())
        } finally {
            hapticField.set(app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge, originalHapticImpl)
            voiceScope.cancel()
        }
    }

    @Test
    fun `viewerService microphone FGS helper tracks active microphone type and timeout`() {
        assertTrue(
            ViewerService.hasMicrophoneForegroundServiceType(
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                isRunning = true,
                currentFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                voiceActive = true,
                microphoneTimedOut = false,
            ),
        )
        assertFalse(
            ViewerService.hasMicrophoneForegroundServiceType(
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                isRunning = true,
                currentFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                voiceActive = true,
                microphoneTimedOut = false,
            ),
        )
        assertFalse(
            ViewerService.hasMicrophoneForegroundServiceType(
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                isRunning = true,
                currentFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                voiceActive = true,
                microphoneTimedOut = true,
            ),
        )
        assertFalse(
            ViewerService.hasMicrophoneForegroundServiceType(
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                isRunning = false,
                currentFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                voiceActive = true,
                microphoneTimedOut = false,
            ),
        )
    }

    @Test
    fun mediaNotificationUsesBroadcastPendingIntentsToNonExportedMediaControlActionReceiver() {
        val manifestFile = locateAppFile("src/main/AndroidManifest.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val receivers = doc.getElementsByTagName("receiver")
        var receiverElement: Element? = null
        for (i in 0 until receivers.length) {
            val element = receivers.item(i) as? Element ?: continue
            if (element.getAttribute("android:name") == ".notifications.MediaControlActionReceiver") {
                receiverElement = element
                break
            }
        }
        assertNotNull("Expected MediaControlActionReceiver in AndroidManifest.xml", receiverElement)
        assertEquals(
            "MediaControlActionReceiver must be non-exported",
            "false",
            receiverElement!!.getAttribute("android:exported"),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { false },
            isMeteredBlocked = { false },
            onPlayDefault = {},
            onPlayParcelMusic = { true },
            onPlayParcelMedia = { true },
            onPlayCustomStream = { true },
            onPause = {},
            onStop = {},
        )
        val mediaSession = MediaSession.Builder(
            app,
            ParcelAudioBridgePlayer(Looper.getMainLooper(), router),
        ).setId("test_media_broadcast_actions").build()
        try {
            val notification = ViewerService.createMediaNotification(
                context = app,
                mediaSession = mediaSession,
                metadata = ParcelMediaDisplayMetadata(title = "Offline FM"),
                isPlaying = true,
                sleepTimerRemainingText = "15m",
            )
            val actions = notification.actions.orEmpty()
            assertEquals(3, actions.size)

            val expectedActions = listOf(
                ViewerService.ACTION_MEDIA_PLAY_PAUSE,
                ViewerService.ACTION_MEDIA_STOP,
                ViewerService.ACTION_MEDIA_SLEEP_TIMER_EXTEND,
            )
            actions.forEachIndexed { index, action ->
                val shadowPi = shadowOf(action.actionIntent)
                assertTrue(
                    "Media action $index must use PendingIntent.getBroadcast",
                    shadowPi.isBroadcast,
                )
                assertEquals(
                    expectedActions[index],
                    shadowPi.savedIntent.action,
                )
                assertEquals(
                    MediaControlActionReceiver::class.java.name,
                    shadowPi.savedIntent.component?.className,
                )
            }
        } finally {
            mediaSession.release()
        }
    }

    @Test
    fun mediaControlActionReceiverDispatchesWhenViewerServiceStoppedAndStopsMediaOnlyService() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        ViewerService.isRunning = false
        ViewerService.clearStopPending()
        ViewerService.activeInstance = null

        val receiver = MediaControlActionReceiver()

        // Cold process: broadcast must never lazily construct ViewerHost.
        assertNull(app.hostOrNull)
        receiver.onReceive(app, Intent(app, MediaControlActionReceiver::class.java).setAction(ViewerService.ACTION_MEDIA_PLAY_PAUSE))
        assertNull("Cold MediaControlActionReceiver must not initialize ViewerHost", app.hostOrNull)

        // Warm host with ViewerService stopped: Play/Pause and Stop dispatch directly to parcelAudio.
        val warmHost = app.host
        val savedBookmark = requireNotNull(
            warmHost.parcelAudio.addBookmark(
                label = "Offline Station",
                url = "https://offline.example/radio.mp3",
            ),
        )
        warmHost.parcelAudio.playBookmark(savedBookmark.id)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("Precondition: ViewerService is stopped", ViewerService.isRunning)

        receiver.onReceive(app, Intent(app, MediaControlActionReceiver::class.java).setAction(ViewerService.ACTION_MEDIA_PLAY_PAUSE))
        shadowOf(Looper.getMainLooper()).idle()

        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { false },
            isMeteredBlocked = { false },
            onPlayDefault = {},
            onPlayParcelMusic = { true },
            onPlayParcelMedia = { true },
            onPlayCustomStream = { true },
            onPause = {},
            onStop = {},
        )
        val mediaSession = MediaSession.Builder(
            app,
            ParcelAudioBridgePlayer(Looper.getMainLooper(), router),
        ).setId("test_receiver_stop_media_only").build()
        try {
            ViewerService.syncMediaNotification(
                context = app,
                mediaSession = mediaSession,
                metadata = ParcelMediaDisplayMetadata(title = "Offline Station"),
                isPlaying = true,
                masterMuted = false,
            )
            assertNotNull(shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID))

            // Mark ViewerService as running in media-only mode and drain prior stop intents.
            ViewerService.isRunning = true
            val shadowApp = shadowOf(app)
            while (shadowApp.nextStoppedService != null) {
                // drain
            }

            receiver.onReceive(app, Intent(app, MediaControlActionReceiver::class.java).setAction(ViewerService.ACTION_MEDIA_STOP))
            shadowOf(Looper.getMainLooper()).idle()

            assertNull(
                "ACTION_MEDIA_STOP must cancel MEDIA_NOTIFICATION_ID = 4",
                shadowOf(nm).getNotification(ViewerService.MEDIA_NOTIFICATION_ID),
            )
            assertTrue(
                "ACTION_MEDIA_STOP while disconnected must mark stopPending on media-only ViewerService",
                ViewerService.stopPending,
            )
            val stoppedService = shadowApp.nextStoppedService
            assertNotNull("ACTION_MEDIA_STOP while disconnected must stop ViewerService", stoppedService)
            assertEquals(ViewerService::class.java.name, stoppedService.component?.className)
        } finally {
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
            mediaSession.release()
            nm.cancelAll()
        }
    }

    private fun locateAppFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../app/$relativePath"),
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }
}

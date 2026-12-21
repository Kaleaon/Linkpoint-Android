package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.data.StreamBookmark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import java.lang.reflect.Proxy
import javax.xml.parsers.DocumentBuilderFactory

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class ParcelAudioMediaLibraryServiceTest {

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
        assertEquals(3, topLevel.size)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_CURRENT_PARCEL, topLevel[0].mediaId)
        assertEquals("Club Neon · CyberCity", topLevel[0].mediaMetadata.subtitle?.toString())
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_STREAM, topLevel[1].mediaId)
        assertEquals(ParcelAudioBrowseTree.MEDIA_ID_FAVORITES, topLevel[2].mediaId)
        assertTrue(topLevel.all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.isPlayable == false })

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
    fun manifestDeclaresMediaPlaybackForegroundServiceTypeOnlyOnViewerService() {
        val manifestFile = locateAppFile("src/main/AndroidManifest.xml")
        assertTrue("Expected AndroidManifest.xml to exist", manifestFile.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val services = doc.getElementsByTagName("service")

        val mediaPlaybackOwners = mutableSetOf<String>()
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
            if (name == "app.linkpoint.viewer.audio.ParcelAudioMediaLibraryService") {
                libraryServiceElement = element
            }
        }

        assertEquals(
            "Only .ViewerService may declare foregroundServiceType=mediaPlayback",
            setOf(".ViewerService"),
            mediaPlaybackOwners,
        )
        assertNotNull("Expected ParcelAudioMediaLibraryService in manifest", libraryServiceElement)
        val libraryEl = libraryServiceElement!!
        assertEquals(
            "ParcelAudioMediaLibraryService must remain exported for Android Auto / AVRCP",
            "true",
            libraryEl.getAttribute("android:exported"),
        )
        assertFalse(
            "ParcelAudioMediaLibraryService must omit android:foregroundServiceType",
            libraryEl.hasAttribute("android:foregroundServiceType"),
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

            // Explicitly exercise Media3's foreground notification callback in both modes.
            service.onUpdateNotification(librarySession, true)
            service.onUpdateNotification(librarySession, false)
            shadowOf(Looper.getMainLooper()).idle()

            assertNull(
                "ParcelAudioMediaLibraryService must never promote itself to foreground",
                shadowOf(service).lastForegroundNotification,
            )
            assertNull(
                "ParcelAudioMediaLibraryService must not post Media3 default notification ID 1001",
                shadowOf(nm).getNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID),
            )
            assertTrue(
                "ParcelAudioMediaLibraryService must not post any notifications",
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
            sessionController.attachExternalSession(librarySession) { active, isPlaying, metadata ->
                bridgePlayer.updatePlaybackState(
                    isActive = active,
                    isPlaying = isPlaying,
                    metadata = metadata,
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

    private fun locateAppFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../app/$relativePath"),
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }
}

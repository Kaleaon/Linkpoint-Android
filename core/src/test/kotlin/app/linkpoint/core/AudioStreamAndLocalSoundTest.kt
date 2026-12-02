package app.linkpoint.core

import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundEvent
import app.linkpoint.core.audio.SoundScene
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioStreamAndLocalSoundTest {

    @Test
    fun streamUrlResolverUnpacksPlsM3uXspfHlsAndShoutcastCandidates() {
        val pls = """
            [playlist]
            NumberOfEntries=2
            File1=http://radio.example.com:8000/stream
            Title1=SL Jazz Club
            File2=http://backup.example.com:8000/stream
        """.trimIndent()
        val parsedPls = StreamUrlResolver.parsePlaylistBody(pls, "http://radio.example.com/listen.pls")
        assertNotNull(parsedPls)
        assertEquals("http://radio.example.com:8000/stream", parsedPls!!.streamUrl)
        assertEquals(listOf("http://backup.example.com:8000/stream"), parsedPls.fallbackUrls)
        assertEquals("SL Jazz Club", parsedPls.playlistTitle)
        assertFalse(parsedPls.isHls)

        val m3u = """
            #EXTM3U
            #EXTINF:-1,Ambient Chill FM
            https://stream.example.org/ambient.mp3
        """.trimIndent()
        val parsedM3u = StreamUrlResolver.parsePlaylistBody(m3u, "https://stream.example.org/listen.m3u")
        assertNotNull(parsedM3u)
        assertEquals("https://stream.example.org/ambient.mp3", parsedM3u!!.streamUrl)
        assertEquals("Ambient Chill FM", parsedM3u.playlistTitle)
        assertFalse(parsedM3u.isHls)

        val hlsManifest = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            segment0.ts
        """.trimIndent()
        val parsedHls = StreamUrlResolver.parsePlaylistBody(hlsManifest, "https://cdn.example.org/live/index.m3u8")
        assertNotNull(parsedHls)
        assertTrue(parsedHls!!.isHls)
        assertEquals("https://cdn.example.org/live/index.m3u8", parsedHls.streamUrl)

        val shoutcast = StreamUrlResolver.buildCandidates("http://dj.example.com:8040")
        assertEquals("http://dj.example.com:8040", shoutcast.streamUrl)
        assertEquals(listOf("http://dj.example.com:8040/;"), shoutcast.fallbackUrls)

        assertFalse(StreamUrlResolver.isPlayableHttpUrl("file:///etc/passwd"))
        assertTrue(StreamUrlResolver.isPlayableHttpUrl("https://stream.example.com/live"))

        assertTrue(StreamUrlResolver.isPermanentHttpFailure(404))
        assertTrue(StreamUrlResolver.isPermanentHttpFailure(410))
        assertTrue(StreamUrlResolver.isPermanentHttpFailure(403))
        assertFalse(StreamUrlResolver.isPermanentHttpFailure(503))
        assertTrue(StreamUrlResolver.looksLikePlaylistContentType("audio/x-scpls; charset=utf-8"))
        assertTrue(StreamUrlResolver.looksLikePlaylistContentType("application/vnd.apple.mpegurl"))
        assertTrue(StreamUrlResolver.isHtmlContentType("text/html; charset=UTF-8"))
        assertFalse(StreamUrlResolver.isHtmlContentType("audio/mpeg"))
    }

    @Test
    fun soundSceneSilencesMutedObjectsAndPublishesActiveSources() {
        val played = ArrayList<UUID>()
        val backend = object : SoundBackend {
            override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) { played += soundId }
            override fun setVolume(channel: Int, left: Float, right: Float) {}
            override fun stop(channel: Int) {}
        }
        val assets = object : SoundAssets {
            override fun request(soundId: UUID) {}
            override fun isReady(soundId: UUID) = true
        }
        val mutedObj = UUID.randomUUID()
        val audibleObj = UUID.randomUUID()
        val mutedSound = UUID.randomUUID()
        val audibleSound = UUID.randomUUID()
        val mutedSet = mutableSetOf(mutedObj)

        val soundScene = SoundScene(backend, assets, mutedIds = { mutedSet })
        soundScene.onEvent(SoundEvent.Trigger(mutedSound, mutedObj, UUID(0, 0), Vec3(10f, 10f, 20f), 1.0f))
        soundScene.onEvent(SoundEvent.Trigger(audibleSound, audibleObj, UUID(0, 0), Vec3(12f, 10f, 20f), 0.9f))

        soundScene.tick(Listener.atYaw(Vec3(10f, 10f, 20f), 0f), SceneStore())

        assertFalse("Muted object's sound must not play", mutedSound in played)
        assertTrue("Audible object's sound must play", audibleSound in played)
        assertEquals(1, soundScene.activeSources.size)
        assertEquals(audibleSound, soundScene.activeSources[0].soundId)
    }
}

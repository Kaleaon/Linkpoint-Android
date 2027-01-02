package app.linkpoint.core

import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.LocalSoundAudition
import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundScene
import app.linkpoint.core.audio.SpatialAudio
import app.linkpoint.core.audio.SpatialSourcePose
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SoundFlags
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class SoundSceneAuditionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class Call(
        val op: String,
        val channel: Int,
        val soundId: UUID? = null,
        val loop: Boolean = false,
        val left: Float = 0f,
        val right: Float = 0f,
    )

    private class FakeBackend : SoundBackend {
        val calls = ArrayList<Call>()
        val sourcePoses = ArrayList<Pair<Int, SpatialSourcePose>>()
        override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) {
            calls += Call("play", channel, soundId, loop, left, right)
        }
        override fun setVolume(channel: Int, left: Float, right: Float) {
            calls += Call("vol", channel, left = left, right = right)
        }
        override fun setSourcePose(channel: Int, pose: SpatialSourcePose) {
            sourcePoses += channel to pose
        }
        override fun stop(channel: Int) {
            calls += Call("stop", channel)
        }
        fun plays() = calls.filter { it.op == "play" }
        fun stops() = calls.filter { it.op == "stop" }
        fun clear() {
            calls.clear()
            sourcePoses.clear()
        }
    }

    private class FakeAssets : SoundAssets {
        val ready = HashSet<UUID>()
        val requested = ArrayList<UUID>()
        override fun request(soundId: UUID): Boolean {
            requested += soundId
            return true
        }
        override fun isReady(soundId: UUID): Boolean = soundId in ready
    }

    private val soundId = UUID.fromString("aaaa1111-0000-4000-8000-000000000001")
    private val backend = FakeBackend()
    private val assets = FakeAssets()
    private var now = 1_000L
    private val sounds = SoundScene(backend, assets, { now })
    private val world = SceneStore()
    private val listener = Listener(Vec3(100f, 100f, 30f), Vec3(1f, 0f, 0f))

    @Test
    fun localAuditionPlaysWithSpatialAttenuationAndRespectsRadiusCutoff() {
        val _ = assets.ready.add(soundId)
        val sourcePos = Vec3(108f, 100f, 30f)
        sounds.setLocalAudition(
            LocalSoundAudition(
                localId = 42L,
                objectId = UUID.fromString("bbbb2222-0000-4000-8000-000000000002"),
                soundId = soundId,
                position = sourcePos,
                gain = 0.8f,
                radius = 10f,
                flags = SoundFlags.LOOP,
            ),
        )

        sounds.tick(listener, world)
        val play = backend.plays().single()
        assertEquals(soundId, play.soundId)
        assertTrue(play.loop)
        val expected = SpatialAudio.spatialize(listener, sourcePos, gain = 0.8f, radius = 10f)
        assertEquals(expected.left, play.left, 1e-5f)
        assertEquals(expected.right, play.right, 1e-5f)
        assertEquals(1, sounds.activeChannels)

        // Moving listener outside the 10 m llSetSoundRadius cube silences the audition.
        backend.clear()
        sounds.tick(Listener(Vec3(119f, 100f, 30f), Vec3(1f, 0f, 0f)), world)
        assertEquals(0, sounds.activeChannels)
        assertEquals(1, backend.stops().size)
    }

    @Test
    fun clearLocalAuditionImmediatelyStopsChannelWithoutWaitingForTick() {
        val _ = assets.ready.add(soundId)
        sounds.setLocalAudition(
            LocalSoundAudition(
                localId = 7L,
                objectId = null,
                soundId = soundId,
                position = Vec3(102f, 100f, 30f),
                gain = 0.7f,
                radius = 15f,
                flags = SoundFlags.LOOP,
            ),
        )
        sounds.tick(listener, world)
        assertEquals(1, sounds.activeChannels)
        backend.clear()

        sounds.clearLocalAudition()
        assertNull(sounds.localAudition)
        assertEquals(0, sounds.activeChannels)
        assertEquals(1, backend.stops().size)

        backend.clear()
        sounds.tick(listener, world)
        assertTrue(backend.plays().isEmpty())
    }

    @Test
    fun stopAllClearsLocalAudition() {
        val _ = assets.ready.add(soundId)
        sounds.setLocalAudition(
            LocalSoundAudition(
                localId = 9L,
                objectId = null,
                soundId = soundId,
                position = Vec3(101f, 100f, 30f),
                gain = 0.9f,
                radius = 0f,
                flags = SoundFlags.LOOP,
            ),
        )
        sounds.tick(listener, world)
        assertEquals(1, sounds.activeChannels)

        sounds.stopAll()
        assertNull(sounds.localAudition)
        assertEquals(0, sounds.activeChannels)
    }
}

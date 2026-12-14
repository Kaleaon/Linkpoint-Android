package app.linkpoint.viewer.audio

import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundEvent
import app.linkpoint.core.audio.SoundScene
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.ObjectSound
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SoundFlags
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.runAoStandCycleLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class SoundControllerPowerProfileTest {
    @Test
    fun soundTickLoopSuspendsInBackgroundWithoutSpatialVoiceAndKeepsVoiceSpatialActiveDuringCall(): Unit = runBlocking {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fgProfile = BackgroundPowerProfile.FOREGROUND
            val bgProfile = BackgroundPowerProfile.BACKGROUND_PAUSED.copy(backgroundVoiceSpatialTickMs = 35L)
            val powerProfile = MutableStateFlow(fgProfile)
            val voiceState = MutableStateFlow(VoiceSessionState.IDLE)
            val isSpatialChannel = MutableStateFlow(false)

            val fullTicks = AtomicInteger(0)
            val voiceSpatialTicks = AtomicInteger(0)

            val job = sc.launch {
                SoundController.runTickLoop(
                    powerProfile = powerProfile,
                    voiceState = voiceState,
                    isSpatialChannel = isSpatialChannel,
                    foregroundTickMs = 25L,
                    onFullTick = { fullTicks.incrementAndGet() },
                    onVoiceSpatialTick = { voiceSpatialTicks.incrementAndGet() },
                )
            }

            // 1. Foreground: full 3D audio + voice spatial ticks run at foreground cadence.
            delay(110L)
            assertTrue("expected foreground full ticks, got ${fullTicks.get()}", fullTicks.get() >= 2)
            assertEquals(0, voiceSpatialTicks.get())

            // 2. Background pause without spatial voice: zero full ticks and zero voice spatial ticks.
            powerProfile.value = bgProfile
            delay(40L)
            val fullAfterPause = fullTicks.get()
            val voiceAfterPause = voiceSpatialTicks.get()
            delay(160L)
            assertEquals("no 10 Hz full ticks while background-paused", fullAfterPause, fullTicks.get())
            assertEquals("no voice spatial ticks when no spatial voice call is active", voiceAfterPause, voiceSpatialTicks.get())

            // 3. Background pause WITH active spatial voice call: voice spatial ticks run, full 3D ticks stay suspended.
            voiceState.value = VoiceSessionState.CONNECTED
            isSpatialChannel.value = true
            delay(150L)
            assertEquals("full 3D object ticks must stay suspended during background voice call", fullAfterPause, fullTicks.get())
            assertTrue(
                "voice spatial ticks must run during active background spatial voice call, got ${voiceSpatialTicks.get()}",
                voiceSpatialTicks.get() >= 2,
            )

            // 4. Spatial voice call ends while still background-paused: suspends again with zero wakeups.
            voiceState.value = VoiceSessionState.CLOSED
            isSpatialChannel.value = false
            delay(40L)
            val voiceAfterDisconnect = voiceSpatialTicks.get()
            delay(140L)
            assertEquals("voice ticks must stop when spatial call disconnects in background", voiceAfterDisconnect, voiceSpatialTicks.get())
            assertEquals(fullAfterPause, fullTicks.get())

            // 5. Return to foreground: full ticks resume promptly.
            powerProfile.value = fgProfile
            delay(110L)
            assertTrue(
                "full ticks must resume on foreground return (before=$fullAfterPause, after=${fullTicks.get()})",
                fullTicks.get() >= fullAfterPause + 2,
            )

            job.cancel()
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun aoStandCycleLoopPausesDuringBackgroundPauseAndResumesInForeground(): Unit = runBlocking {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
            val ticks = AtomicInteger(0)

            val job = sc.launch {
                runAoStandCycleLoop(
                    powerProfile = powerProfile,
                    intervalMs = 25L,
                ) {
                    ticks.incrementAndGet()
                }
            }

            delay(110L)
            assertTrue("expected AO ticks in foreground, got ${ticks.get()}", ticks.get() >= 2)

            powerProfile.value = BackgroundPowerProfile.BACKGROUND_PAUSED
            delay(40L)
            val pausedCount = ticks.get()
            delay(150L)
            assertEquals("AO stand-cycling must pause during background pause", pausedCount, ticks.get())

            powerProfile.value = BackgroundPowerProfile.FOREGROUND
            delay(110L)
            assertTrue(
                "AO stand-cycling must resume on foreground return (before=$pausedCount, after=${ticks.get()})",
                ticks.get() >= pausedCount + 2,
            )

            job.cancel()
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun soundTickLoopSuspendsSceneAndBackendOnBackgroundPauseAndResumesOnForeground(): Unit = runBlocking {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fgProfile = BackgroundPowerProfile.FOREGROUND
            val bgProfile = BackgroundPowerProfile.BACKGROUND_PAUSED.copy(backgroundVoiceSpatialTickMs = 35L)
            val powerProfile = MutableStateFlow(fgProfile)
            val voiceState = MutableStateFlow(VoiceSessionState.IDLE)
            val isSpatialChannel = MutableStateFlow(false)

            val events = CopyOnWriteArrayList<String>()
            val suspendCalls = AtomicInteger(0)
            val resumeCalls = AtomicInteger(0)
            val backendSuspendCalls = AtomicInteger(0)
            val backendResumeCalls = AtomicInteger(0)
            val voiceSpatialTicks = AtomicInteger(0)
            val playing = MutableStateFlow(0)
            val activeSources = MutableStateFlow<List<app.linkpoint.core.audio.ActiveSoundInfo>>(emptyList())

            val fakeBackend = object : SoundBackend {
                val played = CopyOnWriteArrayList<UUID>()
                val stopped = CopyOnWriteArrayList<Int>()
                override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) {
                    played += soundId
                }
                override fun setVolume(channel: Int, left: Float, right: Float) = Unit
                override fun stop(channel: Int) {
                    stopped += channel
                }
                override fun suspend() {
                    backendSuspendCalls.incrementAndGet()
                    events += "backend.suspend"
                }
                override fun resume() {
                    backendResumeCalls.incrementAndGet()
                    events += "backend.resume"
                }
            }
            val requestedAssets = CopyOnWriteArrayList<UUID>()
            val readyAssets = HashSet<UUID>()
            val fakeAssets = object : SoundAssets {
                override fun request(soundId: UUID) {
                    requestedAssets += soundId
                }
                override fun isReady(soundId: UUID): Boolean = soundId in readyAssets
            }

            val loopSoundId = UUID.randomUUID()
            val attachedSoundId = UUID.randomUUID()
            readyAssets += loopSoundId
            readyAssets += attachedSoundId

            val world = SceneStore()
            world.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            1,
                            position = Vec3(102f, 100f, 30f),
                            sound = ObjectSound(loopSoundId, 1f, SoundFlags.LOOP, 0f),
                        ),
                    ),
                ),
            )
            world.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(ObjectSpec(2, position = Vec3(103f, 100f, 30f))),
                ),
            )
            val attachedObjId = world.get(2)!!.fullId!!
            val scene = SoundScene(fakeBackend, fakeAssets)
            scene.onEvent(SoundEvent.Attached(attachedSoundId, attachedObjId, 0.9f, SoundFlags.LOOP))
            val listener = Listener(Vec3(100f, 100f, 30f), Vec3(1f, 0f, 0f))

            val job = sc.launch {
                SoundController.runTickLoop(
                    powerProfile = powerProfile,
                    voiceState = voiceState,
                    isSpatialChannel = isSpatialChannel,
                    foregroundTickMs = 25L,
                    onSuspend = {
                        suspendCalls.incrementAndGet()
                        events += "scene.pause"
                        scene.pause()
                        fakeBackend.suspend()
                        playing.value = 0
                        activeSources.value = emptyList()
                    },
                    onResume = {
                        resumeCalls.incrementAndGet()
                        fakeBackend.resume()
                        events += "scene.resume"
                        scene.resume()
                    },
                    onFullTick = {
                        scene.tick(listener, world)
                        playing.value = scene.activeChannels
                        activeSources.value = scene.activeSources
                    },
                    onVoiceSpatialTick = {
                        voiceSpatialTicks.incrementAndGet()
                    },
                )
            }

            // 1. Foreground: looping object + attached sound start playing.
            delay(100L)
            assertEquals(2, playing.value)
            assertEquals(2, activeSources.value.size)
            assertEquals(0, suspendCalls.get())
            assertEquals(0, resumeCalls.get())

            // 2. Background pause: stops active channels, suspends backend, resets playing/activeSources.
            requestedAssets.clear()
            fakeBackend.played.clear()
            powerProfile.value = bgProfile
            delay(80L)
            assertEquals(1, suspendCalls.get())
            assertEquals(1, backendSuspendCalls.get())
            assertEquals(0, playing.value)
            assertTrue(activeSources.value.isEmpty())
            assertEquals(0, scene.activeChannels)
            assertTrue("active channels must be stopped on suspend", fakeBackend.stopped.size >= 2)

            // 3. While background-paused, incoming 3D sound events emit zero asset requests.
            scene.onEvent(SoundEvent.Trigger(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Vec3(101f, 100f, 30f), 1f))
            scene.onEvent(SoundEvent.Preload(listOf(UUID.randomUUID())))
            assertTrue("no asset fetches during background pause", requestedAssets.isEmpty())

            // 4. Spatial voice call connects in background: voice ticks run without re-invoking suspend/resume.
            voiceState.value = VoiceSessionState.CONNECTED
            isSpatialChannel.value = true
            delay(130L)
            assertTrue("voice spatial ticks must remain active in background", voiceSpatialTicks.get() >= 2)
            assertEquals(1, suspendCalls.get())
            assertEquals(0, resumeCalls.get())
            assertEquals(0, playing.value)

            // 5. Return to foreground: backend and scene resume, and looping object + attached sounds restore.
            voiceState.value = VoiceSessionState.CLOSED
            isSpatialChannel.value = false
            powerProfile.value = fgProfile
            delay(110L)
            assertEquals(1, resumeCalls.get())
            assertEquals(1, backendResumeCalls.get())
            assertEquals(2, playing.value)
            assertEquals(2, activeSources.value.size)
            assertEquals(setOf(loopSoundId, attachedSoundId), fakeBackend.played.toSet())
            assertEquals(
                listOf("scene.pause", "backend.suspend", "backend.resume", "scene.resume"),
                events.toList(),
            )

            job.cancel()
        } finally {
            sc.cancel()
        }
    }
}

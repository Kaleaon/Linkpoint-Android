package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ObservedObjectMediaState
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.handleObjectProperties
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SceneStoreMediaStreamTest {

    private fun stubHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun observeObjectMediaEmitsOnApplyObjectMediaAndRemovalAndIgnoresUnrelatedPrimUpdates() {
        val scene = SceneStore()
        val targetId = UUID(0x1001L, 0x2001L)
        val unrelatedId = UUID(0x1002L, 0x2002L)
        scene.putForTest(SimObject(localId = 101L, fullId = targetId))
        scene.putForTest(SimObject(localId = 102L, fullId = unrelatedId))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val emissions = mutableListOf<SimObject?>()
            val job = scope.launch {
                scene.observeObjectMedia(targetId).collect { emissions += it }
            }

            assertEquals(1, emissions.size)
            assertEquals(targetId, emissions.last()?.fullId)
            val initialMediaRev = scene.mediaRevision.value

            // Unrelated prim updates (non-media) must not bump mediaRevision or emit.
            scene.putForTest(SimObject(localId = 102L, fullId = unrelatedId, position = Vec3(10f, 20f, 30f)))
            scene.putForTest(SimObject(localId = 103L, fullId = UUID.randomUUID(), position = Vec3(5f, 6f, 7f)))
            assertEquals(initialMediaRev, scene.mediaRevision.value)
            assertEquals(1, emissions.size)

            // Media update on a different object bumps mediaRevision, but distinctUntilChanged suppresses targetId.
            scene.applyObjectMedia(
                unrelatedId,
                listOf(MediaEntry(currentUrl = "https://example.com/other")),
                "v-other-1",
            )
            assertEquals(1, emissions.size)

            // Media update on targetId emits the updated SimObject.
            val targetEntry = MediaEntry(
                homeUrl = "https://example.com/home",
                currentUrl = "https://example.com/page1",
                autoPlay = true,
            )
            scene.applyObjectMedia(targetId, listOf(targetEntry), "v-target-1")
            assertEquals(2, emissions.size)
            assertEquals("v-target-1", emissions.last()?.mediaVersion)
            assertEquals("https://example.com/page1", emissions.last()?.mediaEntries?.firstOrNull()?.currentUrl)

            // Removing targetId emits null.
            assertTrue(scene.removeObjectLocal(101L))
            assertEquals(3, emissions.size)
            assertNull(emissions.last())

            job.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun observeObjectMediaEmitsNullOnRegionClear() {
        val scene = SceneStore()
        val targetId = UUID(0x3001L, 0x4001L)
        scene.putForTest(SimObject(localId = 201L, fullId = targetId))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val emissions = mutableListOf<SimObject?>()
            val job = scope.launch {
                scene.observeObjectMedia(targetId).collect { emissions += it }
            }
            assertEquals(1, emissions.size)
            assertNotNull(emissions.last())

            scene.clear()
            assertEquals(2, emissions.size)
            assertNull(emissions.last())

            job.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun observeObjectMediaStateAssumesWornHudOwnerUntilObjectPropertiesArrivesAndTracksImplMutations() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val selfId = UUID(0xAAAA_0010L, 0xBBBB_0010L)
            val otherOwnerId = UUID(0xCCCC_0010L, 0xDDDD_0010L)
            val targetId = UUID(0x5001L, 0x6001L)
            val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
            agentField.isAccessible = true
            agentField.set(session, selfId)

            val entry = MediaEntry(
                homeUrl = "https://example.com/hud",
                currentUrl = "https://example.com/hud",
                permsControl = ObjectMediaPlayback.PERM_OWNER,
                permsInteract = ObjectMediaPlayback.PERM_OWNER,
                autoPlay = true,
            )
            session.scene.putForTest(
                SimObject(
                    localId = 301L,
                    fullId = targetId,
                    ownerId = null,
                    attachmentPoint = AttachmentPoint.HUD_CENTER,
                    mediaEntries = listOf(entry),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )

            val hudStates = mutableListOf<ObservedObjectMediaState>()
            val worldStates = mutableListOf<ObservedObjectMediaState>()
            val hudJob = scope.launch {
                session.observeObjectMediaState(targetId, faceIndex = 0, assumeWornHudOwner = true).collect { hudStates += it }
            }
            val worldJob = scope.launch {
                session.observeObjectMediaState(targetId, faceIndex = 0, assumeWornHudOwner = false).collect { worldStates += it }
            }

            assertTrue(hudStates.last().isOwner)
            assertFalse(hudStates.last().isGroupMember)
            assertFalse(worldStates.last().isOwner)

            // Focus / play / pause / stop emit updated MediaImplState.
            session.focusObjectMedia(targetId, 0)
            assertEquals(MediaPlaybackState.LOADING, hudStates.last().impl?.state)
            assertTrue(hudStates.last().impl?.focused == true)

            session.playObjectMedia(targetId, 0)
            assertEquals(MediaPlaybackState.PLAYING, hudStates.last().impl?.state)

            session.pauseObjectMedia(targetId, 0)
            assertEquals(MediaPlaybackState.PAUSED, hudStates.last().impl?.state)

            session.stopObjectMedia(targetId, 0)
            assertEquals(MediaPlaybackState.STOPPED, hudStates.last().impl?.state)

            // Delivering ObjectProperties with a different owner revokes assumed HUD ownership.
            session.handleObjectProperties(
                Incoming.ObjectProperties(
                    listOf(
                        ObjectPropertiesInfo(
                            objectId = targetId,
                            ownerId = otherOwnerId,
                            name = "Foreign HUD",
                        ),
                    ),
                ),
            )
            assertFalse(hudStates.last().isOwner)
            assertEquals(otherOwnerId, hudStates.last().properties?.ownerId)

            hudJob.cancel()
            worldJob.cancel()
        } finally {
            scope.cancel()
        }
    }
}

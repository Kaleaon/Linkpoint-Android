package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class InWorldTouchGrabReachTest {

    @Test
    fun updateTouchObjectAbortsWithDeGrabAndNoticeWhenMovingOutOfRlvaReach() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val noticeJob = launch(Dispatchers.Unconfined) {
                session.notices.collect { notices += it }
            }
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-grab-test"),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                val nearPos = pillar.position
                session.setAgentPositionForTest(nearPos)
                session.setRlvaEnabled(true)
                val controllerId = UUID(0xBBBB_0002L, 1L)
                val _ = session.rlva.processCommand(controllerId, "Collar", "@fartouch=n")

                val normal = Vec3(0f, 0f, 1f)
                val binormal = Vec3(1f, 0f, 0f)
                assertTrue(
                    session.beginTouchObject(
                        localId = pillar.localId,
                        faceIndex = 0,
                        position = nearPos,
                        uv = Vec3(0.2f, 0.3f, 0f),
                        st = Vec3(0.2f, 0.3f, 0f),
                        normal = normal,
                        binormal = binormal,
                        nowMs = 1_000L,
                    ),
                )
                assertTrue(session.isTouchGrabActive(pillar.localId))

                // Dragging within 1.5 m RLVa limit succeeds and sends ObjectGrabUpdate.
                assertTrue(
                    session.updateTouchObject(
                        localId = pillar.localId,
                        faceIndex = 0,
                        position = nearPos,
                        uv = Vec3(0.3f, 0.4f, 0f),
                        st = Vec3(0.3f, 0.4f, 0f),
                        normal = normal,
                        binormal = binormal,
                        nowMs = 1_060L,
                    ),
                )
                assertTrue(session.isTouchGrabActive(pillar.localId))

                // Move avatar 10 m away -> exceeds @fartouch (1.5 m) limit.
                session.setAgentPositionForTest(Vec3(nearPos.x + 10f, nearPos.y, nearPos.z))
                assertFalse(
                    session.updateTouchObject(
                        localId = pillar.localId,
                        faceIndex = 0,
                        position = nearPos,
                        uv = Vec3(0.4f, 0.5f, 0f),
                        st = Vec3(0.4f, 0.5f, 0f),
                        normal = normal,
                        binormal = binormal,
                        nowMs = 1_120L,
                    ),
                )
                assertFalse("RLVa reach violation must clear activeTouchGrab", session.isTouchGrabActive(pillar.localId))

                val touches = grid.awaitState(what = "ObjectGrab, ObjectGrabUpdate, abort ObjectDeGrab") {
                    it.touchesReceived.takeIf { list -> list.size >= 3 }
                }
                assertFalse(touches[0].isUpdate)
                assertFalse(touches[0].isDeGrab)
                assertTrue(touches[1].isUpdate)
                assertTrue("RLVa violation must send ObjectDeGrab", touches[2].isDeGrab)
                assertEquals(pillar.localId, touches[2].localId)

                val rlvaNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.RlvaTouchDistanceExceeded }
                assertEquals("RLVa violation must emit RlvaTouchDistanceExceeded notice", 1, rlvaNotices.size)

                // Subsequent updateTouchObject after abort is a clean no-op.
                val noticeCountBefore = notices.size
                assertFalse(
                    session.updateTouchObject(
                        localId = pillar.localId,
                        faceIndex = 0,
                        position = nearPos,
                        uv = Vec3(0.5f, 0.6f, 0f),
                        st = Vec3(0.5f, 0.6f, 0f),
                        normal = normal,
                        binormal = binormal,
                        nowMs = 1_200L,
                    ),
                )
                assertEquals(noticeCountBefore, notices.size)
                // The renderer may lift without seeing the abort. It must not send a duplicate DeGrab.
                assertFalse(session.endTouchObject(pillar.localId, 0, nearPos, Vec3.ZERO, Vec3.ZERO))
            } finally {
                noticeJob.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun logoutReleasesActiveTouchGrabWithDeGrabBeforeClosingCircuit() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "disconnect-grab-test"),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                assertTrue(
                    session.beginTouchObject(
                        localId = pillar.localId,
                        faceIndex = 0,
                        position = pillar.position,
                        uv = Vec3(0.5f, 0.5f, 0f),
                        st = Vec3(0.5f, 0.5f, 0f),
                        nowMs = 1_000L,
                    ),
                )
                assertTrue(session.isTouchGrabActive(pillar.localId))

                session.logout()
                assertFalse(session.isTouchGrabActive(pillar.localId))

                val touches = grid.awaitState(what = "ObjectGrab followed by disconnect ObjectDeGrab") {
                    it.touchesReceived.takeIf { list -> list.size >= 2 }
                }
                assertFalse(touches[0].isDeGrab)
                assertTrue("Session disconnect must send ObjectDeGrab", touches[1].isDeGrab)
                assertEquals(pillar.localId, touches[1].localId)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun recycledLocalIdRejectsStaleUpdateAndRelease() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "recycled-grab-test"),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                assertTrue(session.beginTouchObject(pillar.localId, 0, pillar.position, Vec3.ZERO, Vec3.ZERO, nowMs = 1_000L))
                val replacement = pillar.copy(fullId = UUID(1L, pillar.localId))
                session.scene.putForTest(replacement)
                assertFalse(session.updateTouchObject(pillar.localId, 0, pillar.position, Vec3.ZERO, Vec3.ZERO, nowMs = 1_100L))
                assertFalse(session.isTouchGrabActive(pillar.localId))
                assertFalse(session.endTouchObject(pillar.localId, 0, pillar.position, Vec3.ZERO, Vec3.ZERO))

                // The same local ID is usable for a new, deliberate gesture on its new occupant.
                assertTrue(session.beginTouchObject(replacement.localId, 0, replacement.position, Vec3.ZERO, Vec3.ZERO))
                assertTrue(session.endTouchObject(replacement.localId, 0, replacement.position, Vec3.ZERO, Vec3.ZERO))
                assertFalse(session.endTouchObject(replacement.localId, 0, replacement.position, Vec3.ZERO, Vec3.ZERO))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}

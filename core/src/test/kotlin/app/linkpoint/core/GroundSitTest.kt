package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.tools.AoSlot
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end verification of `ViewerSession.sitOnGround()`, animation-backed ground-sit tracking
 * via `AvatarAnimations.SIT_GROUND_IDS`, `AoSlot.GROUND_SIT` activation, `standUp()` latch
 * persistence until ground-sit animations clear, and RLVa `@sit`/`@unsit` enforcement.
 */
class GroundSitTest {

    private suspend fun <T> eventually(timeoutMs: Long = 10_000, what: String, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(25)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test
    fun groundSitAnimationTrackingStandUpLatchAndRlvaGates() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "ground-sit-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val selfAgentId = UUID.fromString(login.agentId)
                val avatarObj = eventually(what = "own avatar in scene") { session.scene.get(40L) }
                assertEquals(0L, avatarObj.parentId)

                // 1. RLVa @sit=n blocks sitOnGround() without sending SIT_ON_GROUND.
                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                session.rlva.processCommand(controllerId, "Restrictor", "@sit=n")
                assertFalse("RLVa @sit=n must block sitOnGround()", session.sitOnGround())
                assertFalse(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                assertEquals(0, grid.sitOnGroundCount.get())

                // Clear @sit=n and sit on ground.
                session.rlva.processCommand(controllerId, "Restrictor", "@sit=y")
                assertTrue(session.sitOnGround())
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)
                assertTrue(session.locomotion.value.isGroundSitting)
                assertEquals(AoSlot.GROUND_SIT, session.locomotion.value.detectSlot())

                // Simulator receives AgentControl.SIT_ON_GROUND and replies with SIT_GROUND animation on unparented avatar.
                eventually<Boolean>(what = "SIT_ON_GROUND received by grid") {
                    if (grid.sitOnGroundCount.get() >= 1 &&
                        grid.controlFlagsReceived.any { (it and AgentControl.SIT_ON_GROUND) != 0L }
                    ) {
                        true
                    } else {
                        null
                    }
                }
                eventually<Boolean>(what = "ground-sit animation in scene") {
                    val anims = session.scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (AvatarAnimations.isGroundSitting(anims)) true else null
                }

                // Movement tick with unparented avatar must keep seated + ground-sitting + AoSlot.GROUND_SIT.
                session.setMovement(forward = 0, strafe = 0)
                assertEquals(0L, session.scene.get(40L)?.parentId)
                assertTrue("Ground-seated unparented avatar must stay seated", session.isSeated.value)
                assertTrue("Ground-seated avatar must stay ground-sitting", session.isGroundSitting.value)
                assertTrue(session.locomotion.value.isGroundSitting)
                assertEquals(AoSlot.GROUND_SIT, session.locomotion.value.detectSlot())

                // 2. RLVa @unsit=n blocks standUp() from a ground sit.
                session.rlva.processCommand(controllerId, "Restrictor", "@unsit=n")
                assertFalse("RLVa @unsit=n must block standUp() from ground sit", session.standUp())
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)
                session.rlva.processCommand(controllerId, "Restrictor", "@unsit=y")

                // 3. Standing up maintains AgentControl.STAND_UP while simulator still holds SIT_GROUND animation.
                grid.holdGroundSitOnStandUp = true
                val standCountBefore = grid.standUpCount.get()
                assertTrue(session.standUp())
                assertFalse(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                eventually<Boolean>(what = "repeated STAND_UP while ground-sit animation still active") {
                    if (grid.standUpCount.get() >= standCountBefore + 2) true else null
                }

                // Once simulator clears ground-sit animation, avatar stays standing cleanly.
                grid.holdGroundSitOnStandUp = false
                grid.groundSeated = false
                grid.sendAvatarAnimations(emptyList())
                eventually<Boolean>(what = "ground-sit animation cleared") {
                    val anims = session.scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (!AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertFalse(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                assertFalse(session.locomotion.value.isGroundSitting)
                assertEquals(AoSlot.STAND, session.locomotion.value.detectSlot())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}

package app.linkpoint.viewer.ui

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ViewerHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class DesktopAvatarRecoveryMenuActionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        host = ViewerHost(app)
        host.updateLayoutViewport(1440, 900)
    }

    @After
    fun tearDown() {
        host.close()
    }

    @Test
    fun executeDesktopMenuAction_dispatchesAvatarRecoveryCommandsOnlyWhenConnected() {
        assertNull(host.pendingSkeletonReset.value)
        executeDesktopMenuAction(
            action = DesktopMenuAction.ResetSkeleton,
            host = host,
            session = host.session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertNull(
            "ResetSkeleton must not trigger while disconnected",
            host.pendingSkeletonReset.value,
        )
        val rebakeRequestsBeforeDisconnected = host.session.chat.value.count {
            it.kind == ChatKind.SYSTEM && it.systemReason == SystemChatReason.RequestedAppearanceRebake
        }
        assertEquals(AppearanceSyncState.Idle, host.session.appearanceSyncState.value)
        executeDesktopMenuAction(
            action = DesktopMenuAction.ForceAppearanceRebake,
            host = host,
            session = host.session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals(
            "ForceAppearanceRebake must not invoke rebakeAvatarTextures() while disconnected",
            AppearanceSyncState.Idle,
            host.session.appearanceSyncState.value,
        )
        assertEquals(
            "ForceAppearanceRebake must not emit a rebake system chat entry while disconnected",
            rebakeRequestsBeforeDisconnected,
            host.session.chat.value.count {
                it.kind == ChatKind.SYSTEM && it.systemReason == SystemChatReason.RequestedAppearanceRebake
            },
        )

        val dir = Files.createTempDirectory("desktop-avatar-recovery-test").toFile()
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val http = UrlConnectionHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val localSession = ViewerSession(
                http = http,
                scope = sessionScope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            LocalGridServer(
                dir.resolve("residents.properties"),
                "127.0.0.1",
                httpPort = 0,
                udpPort = 0,
            ).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                runBlocking {
                    val login = LoginClient.login(
                        http,
                        LoginRequest(
                            grid,
                            "Desktop Avatar Recovery",
                            "local",
                            deviceId = "dev-desktop-avatar-recovery",
                        ),
                    )
                    localSession.connect(login)
                    try {
                        assertEquals(ConnectionState.CONNECTED, localSession.state.value)
                        executeDesktopMenuAction(
                            action = DesktopMenuAction.ResetSkeleton,
                            host = host,
                            session = localSession,
                            onOpenAppearance = {},
                            onSelectDestination = {},
                            onToggleFloater = {},
                        )
                        assertNotNull(
                            "ResetSkeleton must invoke host.requestAvatarSkeletonReset() when connected",
                            host.pendingSkeletonReset.value,
                        )

                        val rebakeRequestsBeforeConnected = localSession.chat.value.count {
                            it.kind == ChatKind.SYSTEM && it.systemReason == SystemChatReason.RequestedAppearanceRebake
                        }
                        val connectedRebakeFeedback = mutableListOf<String>()
                        executeDesktopMenuAction(
                            action = DesktopMenuAction.ForceAppearanceRebake,
                            host = host,
                            session = localSession,
                            onOpenAppearance = {},
                            onSelectDestination = {},
                            onToggleFloater = {},
                            onActionFeedback = { connectedRebakeFeedback += it },
                        )
                        assertTrue(
                            "ForceAppearanceRebake must not report an unexpected error while connected: $connectedRebakeFeedback",
                            connectedRebakeFeedback.isEmpty(),
                        )
                        assertEquals(
                            "ForceAppearanceRebake must dispatch rebakeAvatarTextures() and emit a rebake system chat entry when connected",
                            rebakeRequestsBeforeConnected + 1,
                            localSession.chat.value.count {
                                it.kind == ChatKind.SYSTEM && it.systemReason == SystemChatReason.RequestedAppearanceRebake
                            },
                        )
                    } finally {
                        localSession.logout()
                    }
                }
            }
        } finally {
            sessionScope.cancel()
            dir.deleteRecursively()
        }
    }
}

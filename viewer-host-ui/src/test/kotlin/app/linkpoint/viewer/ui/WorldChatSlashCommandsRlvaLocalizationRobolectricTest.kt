package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.terrain.TerrainPatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class WorldChatSlashCommandsRlvaLocalizationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rlvaSlashCommandResponsesLocalizeWithContextAndFallbackWithoutContext() = runBlocking {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val deConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.GERMAN)
        }
        val deContext = baseContext.createConfigurationContext(deConfig)
        val dir = Files.createTempDirectory("linkpoint-rlva-slash-i18n-test").toFile()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Locale Tester", "local", deviceId = "dev-rlva-i18n"))
                session.connect(login)

                val lockObj = UUID.randomUUID()
                val peerId = UUID(6L, 66L)
                session.scene.putForTest(
                    SimObject(
                        localId = 12L,
                        fullId = peerId,
                        pcode = PCode.AVATAR,
                        position = Vec3(132f, 130f, 30f),
                        text = "Alice Target",
                    ),
                )

                val expectedLocalizedLookupError = deContext.getString(UiComponentsR.string.world_chat_error_resident_lookup_rlva)
                assertFalse(expectedLocalizedLookupError == "Resident lookup is restricted by RLVa")

                session.rlva.enabled = true
                val _ = session.rlva.processCommand(lockObj, "RlvaPrivacyHud", "@shownames=n")
                for (cmd in listOf("/tp2 Alice", "/follow Alice", "/lookat Alice")) {
                    val localized = dispatchChatOrSlashCommandResult(session = session, raw = cmd, context = deContext)
                    assertTrue("Expected localized Error for $cmd, got $localized", localized is SlashCommandDispatchResult.Error)
                    assertEquals(expectedLocalizedLookupError, (localized as SlashCommandDispatchResult.Error).message)

                    val fallback = dispatchChatOrSlashCommandResult(session = session, raw = cmd, context = null)
                    assertTrue("Expected fallback Error for $cmd, got $fallback", fallback is SlashCommandDispatchResult.Error)
                    assertEquals("Resident lookup is restricted by RLVa", (fallback as SlashCommandDispatchResult.Error).message)
                }

                val _ = session.rlva.processCommand(lockObj, "RlvaPrivacyHud", "@shownames=y")
                val _ = session.rlva.processCommand(lockObj, "RlvaPrivacyHud", "@showloc=n")
                val curPos = session.agentPosition.value ?: Vec3(128f, 128f, 30f)
                val patchX = curPos.x.toInt().coerceIn(0, 255) / 16
                val patchY = curPos.y.toInt().coerceIn(0, 255) / 16
                session.heightmap.put(TerrainPatch(patchX, patchY, FloatArray(16 * 16) { 24.5f }))

                val expectedLocalizedFlr = deContext.getString(UiComponentsR.string.world_chat_status_teleport_ground_redacted)
                assertFalse(expectedLocalizedFlr == "Teleporting to ground")
                val localizedFlr = dispatchChatOrSlashCommandResult(session = session, raw = "/flr", context = deContext)
                assertTrue("Expected localized Status for /flr, got $localizedFlr", localizedFlr is SlashCommandDispatchResult.Status)
                val localizedFlrMsg = (localizedFlr as SlashCommandDispatchResult.Status).message
                assertEquals(expectedLocalizedFlr, localizedFlrMsg)
                assertFalse(localizedFlrMsg.any { it.isDigit() })

                val fallbackFlr = dispatchChatOrSlashCommandResult(session = session, raw = "/flr", context = null)
                assertEquals(SlashCommandDispatchResult.Status("Teleporting to ground"), fallbackFlr)

                val expectedLocalizedTp2cam = deContext.getString(UiComponentsR.string.world_chat_status_teleport_camera_redacted)
                assertFalse(expectedLocalizedTp2cam == "Teleporting to camera")
                val localizedTp2cam = dispatchChatOrSlashCommandResult(
                    session = session,
                    raw = "/tp2cam",
                    context = deContext,
                    cameraEyeProvider = { Vec3(142.3f, 99.8f, 250.4f) },
                )
                assertTrue("Expected localized Status for /tp2cam, got $localizedTp2cam", localizedTp2cam is SlashCommandDispatchResult.Status)
                val localizedTp2camMsg = (localizedTp2cam as SlashCommandDispatchResult.Status).message
                assertEquals(expectedLocalizedTp2cam, localizedTp2camMsg)
                assertFalse(localizedTp2camMsg.any { it.isDigit() })

                val fallbackTp2cam = dispatchChatOrSlashCommandResult(
                    session = session,
                    raw = "/tp2cam",
                    context = null,
                    cameraEyeProvider = { Vec3(142.3f, 99.8f, 250.4f) },
                )
                assertEquals(SlashCommandDispatchResult.Status("Teleporting to camera"), fallbackTp2cam)
            }
        } finally {
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }
}

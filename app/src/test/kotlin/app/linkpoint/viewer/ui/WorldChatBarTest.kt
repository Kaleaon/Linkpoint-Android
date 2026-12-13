package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.sim.LocalGridServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WorldChatBarTest {

    @Test
    fun parseLocalChatCommandHandlesSayShoutWhisperAndBlank() {
        assertNull(parseLocalChatCommand("   "))

        val say = parseLocalChatCommand("Hello world", LocalChatRange.SAY)
        assertEquals(ParsedLocalChatCommand("Hello world", chatType = 1, channel = 0), say)

        val shout = parseLocalChatCommand("  Attention!  ", LocalChatRange.SHOUT)
        assertEquals(ParsedLocalChatCommand("Attention!", chatType = 2, channel = 0), shout)

        val whisper = parseLocalChatCommand("psst", LocalChatRange.WHISPER)
        assertEquals(ParsedLocalChatCommand("psst", chatType = 0, channel = 0), whisper)
    }

    @Test
    fun parseLocalChatCommandSupportsSlashChannelsAndPreservesEmotes() {
        val positiveChannel = parseLocalChatCommand("/1 dance", LocalChatRange.SAY)
        assertEquals(ParsedLocalChatCommand("dance", chatType = 1, channel = 1), positiveChannel)

        val negativeChannel = parseLocalChatCommand("/-42 reset hud", LocalChatRange.SHOUT)
        assertEquals(ParsedLocalChatCommand("reset hud", chatType = 2, channel = -42), negativeChannel)

        // Channel prefix with no message body should be ignored cleanly.
        assertNull(parseLocalChatCommand("/1   ", LocalChatRange.SAY))

        // Standard SL emote /me must remain on channel 0 intact.
        val emote = parseLocalChatCommand("/me waves hello", LocalChatRange.SAY)
        assertEquals(ParsedLocalChatCommand("/me waves hello", chatType = 1, channel = 0), emote)
    }

    @Test
    fun localChatRangeCyclesSayShoutWhisperSay() {
        assertEquals(LocalChatRange.SHOUT, LocalChatRange.SAY.next())
        assertEquals(LocalChatRange.WHISPER, LocalChatRange.SHOUT.next())
        assertEquals(LocalChatRange.SAY, LocalChatRange.WHISPER.next())
    }

    @Test
    fun worldScreenWiresBottomChatBarWithKeyboardFocusAndSendSupport() {
        fun read(relPath: String): String {
            val f = listOf(File(relPath), File("app", relPath)).first { it.exists() }
            return f.readText()
        }

        val worldScreen = read("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")
        val chatBar = read("src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt")

        assertTrue("WorldScreen must render WorldChatBar", worldScreen.contains("WorldChatBar("))
        assertTrue("WorldChatBar must be anchored at BottomCenter", worldScreen.contains(".align(Alignment.BottomCenter)"))
        assertTrue("WorldChatBar must suppress 3D WASD keys while focused", chatBar.contains(".worldTextInputFocus(host.worldInput)"))
        assertTrue("WorldChatBar must support keyboard Send", chatBar.contains("ImeAction.Send"))
        assertTrue("WorldChatBar must dispatch local chat via host.session.sendChat", chatBar.contains("host.session.sendChat("))
        assertTrue("WorldScreen must restore viewport focus on chat dismissal", worldScreen.contains("onDismissed = {"))
        assertTrue("WorldScreen must restore viewport focus after HUD touch clicks", worldScreen.contains("shouldRestoreViewportFocusAfterHudTouch("))
        assertTrue("WorldScreen must guard SIT_OR_STAND against disconnected sessions", worldScreen.contains("host.session.state.value == ConnectionState.CONNECTED"))
    }

    @Test
    fun focusRecoveryRestoresViewportOnHudTouchAndChatDismissalWhilePreservingKeyboardTraversal() {
        // Touch click on non-text HUD button restores viewport focus when no overlay or text input is active.
        assertTrue(
            shouldRestoreViewportFocusAfterHudTouch(
                isTouchMode = true,
                anyOverlayOpen = false,
                textInputFocused = false,
            ),
        )
        // Touching a text field or opening an overlay must NOT steal focus back to the 3D surface.
        assertEquals(
            false,
            shouldRestoreViewportFocusAfterHudTouch(
                isTouchMode = true,
                anyOverlayOpen = false,
                textInputFocused = true,
            ),
        )
        assertEquals(
            false,
            shouldRestoreViewportFocusAfterHudTouch(
                isTouchMode = true,
                anyOverlayOpen = true,
                textInputFocused = false,
            ),
        )
        // Keyboard traversal (Shift+Tab -> InputMode.Keyboard) must NOT be overridden.
        assertEquals(
            false,
            shouldRestoreViewportFocusAfterHudTouch(
                isTouchMode = false,
                anyOverlayOpen = false,
                textInputFocused = false,
            ),
        )

        // Chat dismissal restores viewport focus in touch mode OR when keyboard Escape cleared HUD focus.
        assertTrue(
            shouldRestoreViewportFocusAfterChatDismissal(
                isActive = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                isTouchMode = true,
                composeHudFocused = true,
            ),
        )
        assertTrue(
            shouldRestoreViewportFocusAfterChatDismissal(
                isActive = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                isTouchMode = false,
                composeHudFocused = false,
            ),
        )
        // Shift+Tab moving keyboard focus from chat bar to another HUD button must stay on that HUD button.
        assertEquals(
            false,
            shouldRestoreViewportFocusAfterChatDismissal(
                isActive = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                isTouchMode = false,
                composeHudFocused = true,
            ),
        )
    }

    @Test
    fun resolveSitTargetIdFallsBackToObjectFullIdAndIgnoresAvatars() {
        val objId = java.util.UUID.randomUUID()
        val explicitId = java.util.UUID.randomUUID()
        val simObj = app.linkpoint.core.scene.SimObject(localId = 10L, fullId = objId)

        val fallbackHit = app.linkpoint.core.scene.PickHit(
            obj = simObj,
            distance = 3f,
            worldPoint = app.linkpoint.core.scene.Vec3.ZERO,
            localPoint = app.linkpoint.core.scene.Vec3.ZERO,
            faceIndex = 0,
            uv = app.linkpoint.core.scene.Vec3.ZERO,
            isAvatar = false,
            fullId = null,
        )
        assertEquals(objId, resolveSitTargetId(fallbackHit))

        val explicitHit = fallbackHit.copy(fullId = explicitId)
        assertEquals(explicitId, resolveSitTargetId(explicitHit))

        val avatarHit = explicitHit.copy(isAvatar = true)
        assertNull(resolveSitTargetId(avatarHit))
        assertNull(resolveSitTargetId(null))
    }

    @Test
    fun parseViewerSlashCommandSupportsLumiyaNavigationSocialAndChatCommands() {
        assertNull(parseViewerSlashCommand("   "))

        // Local coordinates via spaces, commas, or slashes
        assertEquals(
            SlashCommandAction.TeleportLocalCoords(128f, 64f, 30f),
            parseViewerSlashCommand("/tp 128 64 30"),
        )
        assertEquals(
            SlashCommandAction.TeleportLocalCoords(128f, 64f, null),
            parseViewerSlashCommand("/tp 128, 64"),
        )

        // Region + coords or SLurl
        assertEquals(
            SlashCommandAction.TeleportDestination("Ahern", 128f, 128f, 25f),
            parseViewerSlashCommand("/tp Ahern/128/128/25"),
        )
        assertEquals(
            SlashCommandAction.TeleportDestination("Ahern", 100f, 200f, 35f),
            parseViewerSlashCommand("/tp secondlife://Ahern/100/200/35"),
        )
        assertEquals(
            SlashCommandAction.TeleportDestination("Sandbox Island", 50f, 60f, 22f),
            parseViewerSlashCommand("/tp Sandbox Island 50 60 22"),
        )

        // Home, Set Home, Landmark, Follow, Stop, LookAt
        assertEquals(SlashCommandAction.TeleportHome, parseViewerSlashCommand("/home"))
        assertEquals(SlashCommandAction.TeleportHome, parseViewerSlashCommand("/gth"))
        assertEquals(SlashCommandAction.SetHomeHere, parseViewerSlashCommand("/sethome"))
        assertEquals(SlashCommandAction.CreateLandmarkHere(null), parseViewerSlashCommand("/landmark"))
        assertEquals(SlashCommandAction.CreateLandmarkHere("Club Dock"), parseViewerSlashCommand("/landmark Club Dock"))
        assertEquals(SlashCommandAction.FollowResident("Pal Friendly"), parseViewerSlashCommand("/follow Pal Friendly"))
        assertEquals(SlashCommandAction.StopAutoPilot, parseViewerSlashCommand("/stop"))
        assertEquals(SlashCommandAction.LookAtResident("Pal"), parseViewerSlashCommand("/lookat Pal"))

        // Chat range overrides & emotes & channels
        assertEquals(
            SlashCommandAction.SendChat("hello everyone", LocalChatRange.SHOUT.chatType, 0),
            parseViewerSlashCommand("/shout hello everyone", LocalChatRange.SAY),
        )
        assertEquals(
            SlashCommandAction.SendChat("quiet message", LocalChatRange.WHISPER.chatType, 0),
            parseViewerSlashCommand("/whisper quiet message", LocalChatRange.SHOUT),
        )
        assertEquals(
            SlashCommandAction.SendChat("normal say", LocalChatRange.SAY.chatType, 0),
            parseViewerSlashCommand("/say normal say", LocalChatRange.SHOUT),
        )
        assertEquals(
            SlashCommandAction.SendChat("/me dances", LocalChatRange.SAY.chatType, 0),
            parseViewerSlashCommand("/me dances", LocalChatRange.SAY),
        )
        assertEquals(
            SlashCommandAction.SendChat("activate", LocalChatRange.SAY.chatType, 42),
            parseViewerSlashCommand("/42 activate", LocalChatRange.SAY),
        )
    }

    @Test
    fun dispatchChatOrSlashCommandResultReturnsStructuredStatusAndErrorWithoutClearingUnmatchedQuery() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-slash-result-test").toFile()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )

            // Disconnected session ignores commands cleanly
            val disconnected = dispatchChatOrSlashCommandResult(session, "/stop")
            assertTrue(disconnected is SlashCommandDispatchResult.Ignored)
            assertFalse(disconnected.clearInput)

            LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Slash Tester", "local", deviceId = "dev-slash-res"))
                session.connect(login)

                // Blank input is ignored
                val blank = dispatchChatOrSlashCommandResult(session, "   ")
                assertTrue(blank is SlashCommandDispatchResult.Ignored)
                assertFalse(blank.clearInput)

                // Valid /stop returns Status and clears input
                val stopped = dispatchChatOrSlashCommandResult(session, "/stop")
                assertTrue("Expected Status for /stop, got $stopped", stopped is SlashCommandDispatchResult.Status)
                assertTrue(stopped.clearInput)
                assertTrue((stopped as SlashCommandDispatchResult.Status).message.contains("Auto-Pilot", ignoreCase = true))

                // Unmatched /follow returns Error and preserves input text (clearInput == false)
                val missingFollow = dispatchChatOrSlashCommandResult(session, "/follow NobodyHere")
                assertTrue("Expected Error for unmatched /follow, got $missingFollow", missingFollow is SlashCommandDispatchResult.Error)
                assertFalse("Unmatched /follow must not clear input", missingFollow.clearInput)
                assertTrue((missingFollow as SlashCommandDispatchResult.Error).message.contains("NobodyHere"))

                // Unmatched /lookat returns Error and preserves input text (clearInput == false)
                val missingLookAt = dispatchChatOrSlashCommandResult(session, "/lookat GhostResident")
                assertTrue("Expected Error for unmatched /lookat, got $missingLookAt", missingLookAt is SlashCommandDispatchResult.Error)
                assertFalse("Unmatched /lookat must not clear input", missingLookAt.clearInput)
                assertTrue((missingLookAt as SlashCommandDispatchResult.Error).message.contains("GhostResident"))

                session.logout()
            }
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun stopSlashCommandRoutesThroughHostStopWalkToWaypoint() {
        fun read(relPath: String): String {
            val f = listOf(File(relPath), File("app", relPath)).first { it.exists() }
            return f.readText()
        }

        val chatBar = read("src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt")
        assertTrue(
            "dispatchChatOrSlashCommand(host, ...) must wire onStopAutoPilot to host.stopWalkToWaypoint",
            chatBar.contains("onStopAutoPilot = { reason -> host.stopWalkToWaypoint(reason) }"),
        )
        assertTrue(
            "SlashCommandAction.StopAutoPilot must invoke onStopAutoPilot(\"Auto-Pilot stopped\")",
            chatBar.contains("SlashCommandAction.StopAutoPilot -> onStopAutoPilot(\"Auto-Pilot stopped\")"),
        )
    }

    @Test
    fun compactPhoneChatBarProvidesAtLeast180DpInputWidthAndKeepsRangeChannelLabels() {
        val width360 = computeChatBarInputWidthDp(360f)
        assertTrue(
            "Expected >= 180dp usable BasicTextField width on 360dp phone, got ${width360}dp",
            width360 >= 180f,
        )
        val width390 = computeChatBarInputWidthDp(390f)
        assertTrue("Expected >= 210dp usable width on 390dp phone, got ${width390}dp", width390 >= 210f)
        val width412 = computeChatBarInputWidthDp(412f)
        assertTrue("Expected >= 230dp usable width on 412dp phone, got ${width412}dp", width412 >= 230f)

        fun read(relPath: String): String {
            val f = listOf(File(relPath), File("app", relPath)).first { it.exists() }
            return f.readText()
        }

        val chatBar = read("src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt")
        val worldScreen = read("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")
        assertTrue("WorldChatBar must expose compactLayout parameter", chatBar.contains("compactLayout: Boolean = false"))
        assertTrue("WorldChatBar must preserve world_chat_range_toggle", chatBar.contains("testTag(\"world_chat_range_toggle\")"))
        assertTrue("WorldChatBar must preserve world_chat_channel_label", chatBar.contains("testTag(\"world_chat_channel_label\")"))
        assertTrue("WorldChatBar must preserve world_chat_input", chatBar.contains("testTag(\"world_chat_input\")"))
        assertTrue("WorldScreen must wire compactLayout = isCompactChatBar", worldScreen.contains("compactLayout = isCompactChatBar"))
    }

    @Test
    fun mergeDictatedTextPreservesChannelPrefixesEmotesAndExistingText() {
        assertEquals("hello everyone", mergeDictatedText("", "  hello everyone  "))
        assertEquals("hello everyone", mergeDictatedText("   ", "hello everyone"))
        assertEquals("/1 dance", mergeDictatedText("/1", "dance"))
        assertEquals("/1 dance", mergeDictatedText("/1 ", "dance"))
        assertEquals("/-42 reset hud", mergeDictatedText("/-42", "reset hud"))
        assertEquals("/me waves hello", mergeDictatedText("/me", "waves hello"))
        assertEquals("Hi there how are you", mergeDictatedText("Hi there", "how are you"))
        assertEquals("/1", mergeDictatedText("/1", "   "))

        // Merged dictated text with channel prefix still parses cleanly under Say/Shout/Whisper
        val mergedShout = mergeDictatedText("/7", "attention please")
        assertEquals(
            ParsedLocalChatCommand("attention please", chatType = LocalChatRange.SHOUT.chatType, channel = 7),
            parseLocalChatCommand(mergedShout, LocalChatRange.SHOUT),
        )
        val mergedWhisper = mergeDictatedText("", "quiet note")
        assertEquals(
            ParsedLocalChatCommand("quiet note", chatType = LocalChatRange.WHISPER.chatType, channel = 0),
            parseLocalChatCommand(mergedWhisper, LocalChatRange.WHISPER),
        )
    }

    @Test
    fun worldChatBarWiresVoiceDictationControlsAndManifestQuery() {
        fun read(relPath: String): String {
            val f = listOf(File(relPath), File("app", relPath)).first { it.exists() }
            return f.readText()
        }

        val chatBar = read("src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt")
        val manifest = read("src/main/AndroidManifest.xml")
        val settings = read("src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt")

        assertTrue("WorldChatBar must create ChatVoiceDictationController", chatBar.contains("ChatVoiceDictationController("))
        assertTrue("WorldChatBar must gate mic button on recognition availability", chatBar.contains("isRecognitionAvailable("))
        assertTrue("WorldChatBar must request RECORD_AUDIO permission", chatBar.contains("Manifest.permission.RECORD_AUDIO"))
        assertTrue("WorldChatBar must expose world_chat_dictate mic button", chatBar.contains("testTag(\"world_chat_dictate\")"))
        assertTrue("WorldChatBar must expose world_chat_dictate_status listening indicator", chatBar.contains("testTag(\"world_chat_dictate_status\")"))
        assertTrue("WorldChatBar must read host.autoSendDictatedChat", chatBar.contains("host.autoSendDictatedChat"))
        assertTrue("SettingsScreen must expose auto-send dictated chat toggle", settings.contains("settings_auto_send_dictated_chat_toggle"))
        assertTrue("AndroidManifest must declare RecognitionService query for Android 11+", manifest.contains("android.speech.RecognitionService"))
    }
}

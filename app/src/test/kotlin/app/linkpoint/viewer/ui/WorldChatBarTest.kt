package app.linkpoint.viewer.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.NearbyChatToastChromeStyle
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.WorldChatBarChromeStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.LiquidGlassDrawCache
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.macAquaGelColorStops
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class WorldChatBarTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private fun readUiPackageSource(): String = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")

    private fun readUiDeclaration(symbol: String): String = KotlinPackageSourceLookup.readDeclarationBlock("app", "app.linkpoint.viewer.ui", symbol)

    private fun readAppTestSource(relPath: String): String {
        if (File(relPath).name == "WorldScreen.kt") {
            return KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        }
        return KotlinPackageSourceLookup.readAppSource(relPath)
    }

    @Test
    fun worldScreenWiresBottomChatBarWithKeyboardFocusAndSendSupport() {
        val worldScreen = readAppTestSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")
        val chatBar = readUiPackageSource()

        assertTrue("WorldScreen must render WorldChatBar", worldScreen.contains("WorldChatBar("))
        assertTrue("WorldChatBar must be anchored at BottomCenter", worldScreen.contains(".align(Alignment.BottomCenter)"))
        assertTrue("WorldChatBar must suppress 3D WASD keys and soft keys while focused", chatBar.contains(".autoWorldTextInputFocus()"))
        assertTrue("WorldChatBar must support keyboard Send", chatBar.contains("ImeAction.Send"))
        assertTrue("WorldChatBar must dispatch local chat via host.session.sendChat", chatBar.contains("host.session.sendChat("))
        assertTrue(
            "WorldScreen must restore viewport focus on chat dismissal",
            worldScreen.contains("shouldRestoreViewportFocusAfterChatDismissal("),
        )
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
        val scope = liveIoTestScope()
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
    fun followSlashCommandWhileSeatedReturnsErrorWithoutClearingInputAndSucceedsAfterStanding() = runBlocking {
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val scope = liveIoTestScope()
        val grid = MockGrid().start()
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val login = LoginClient.login(
                http,
                LoginRequest(
                    grid = Grid("local", "MockGrid", grid.loginUrl),
                    username = "Slash Tester",
                    password = "secret",
                    deviceId = "dev-slash-follow-seated",
                ),
            )
            session.connect(login)

            // Wait for MockGrid's CoarseLocationUpdate + UUID name resolution for Visiting Avatar.
            val _ = withTimeout(5_000L) {
                session.nearby.first { list ->
                    list.any { it.name == "Visiting Avatar" }
                }
            }

            assertTrue(session.sitOnGround())
            assertTrue(session.isSeated.value)

            val seatedResult = dispatchChatOrSlashCommandResult(session, "/follow Visiting")
            assertTrue("Expected Error for seated /follow, got $seatedResult", seatedResult is SlashCommandDispatchResult.Error)
            assertFalse("Seated /follow must not clear input", seatedResult.clearInput)
            assertEquals(
                "Stand up before moving",
                (seatedResult as SlashCommandDispatchResult.Error).message,
            )
            assertEquals(AutoPilotState.Idle, session.autoPilot.value)

            assertTrue(session.standUp())
            assertFalse(session.isSeated.value)

            val standingResult = dispatchChatOrSlashCommandResult(session, "/follow Visiting")
            assertTrue("Expected Status for standing /follow, got $standingResult", standingResult is SlashCommandDispatchResult.Status)
            assertTrue("Standing /follow should clear input", standingResult.clearInput)
            assertTrue(session.autoPilot.value is AutoPilotState.Following)

            session.logout()
        } finally {
            scope.cancel()
            grid.close()
        }
    }

    @Test
    fun stopSlashCommandRoutesThroughHostStopWalkToWaypoint() {
        val chatBar = readUiPackageSource()
        assertTrue(
            "dispatchChatOrSlashCommand(host, ...) must wire onStopAutoPilot to host.stopWalkToWaypoint",
            chatBar.contains("onStopAutoPilot = { reason -> host.stopWalkToWaypoint(reason) }"),
        )
        assertTrue(
            "SlashCommandAction.StopAutoPilot must invoke onStopAutoPilot(...)",
            chatBar.contains("SlashCommandAction.StopAutoPilot -> onStopAutoPilot("),
        )
    }

    @Test
    fun compactPhoneChatBarProvidesAtLeast180DpInputWidthAndKeepsRangeChannelLabels() {
        val chatBar = readUiPackageSource()
        val worldScreen = readAppTestSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")
        assertTrue("WorldChatBar must expose compactLayout parameter", chatBar.contains("compactLayout: Boolean = false"))
        assertTrue("WorldChatBar must preserve world_chat_range_toggle", chatBar.contains("testTag(\"world_chat_range_toggle\")"))
        assertTrue("WorldChatBar must preserve world_chat_channel_label", chatBar.contains("testTag(\"world_chat_channel_label\")"))
        assertTrue("WorldChatBar must preserve world_chat_input", chatBar.contains("testTag(\"world_chat_input\")"))
        assertTrue("WorldChatBar must emit outgoing local chat typing indicators", chatBar.contains("setLocalChatTyping(true)") && chatBar.contains("setLocalChatTyping(false)"))
        assertTrue("WorldChatBar must suppress outgoing local typing for slash commands", chatBar.contains("!text.trimStart().startsWith(\"/\")"))
        assertTrue("WorldChatBar must clear outgoing local typing on disposal", chatBar.contains("DisposableEffect(host)"))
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
        val chatBar = readUiPackageSource()
        val manifest = readAppTestSource("src/main/AndroidManifest.xml")
        val settings = KotlinPackageSourceLookup.readAppSource(
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/SettingsChatAndPrivacySections.kt",
        )

        assertTrue("WorldChatBar must create ChatVoiceDictationController", chatBar.contains("ChatVoiceDictationController("))
        assertTrue("WorldChatBar must gate mic button on recognition availability", chatBar.contains("isRecognitionAvailable("))
        assertTrue("WorldChatBar must request RECORD_AUDIO permission via shared controller", chatBar.contains("rememberMicrophonePermissionRequester("))
        assertTrue("WorldChatBar must expose world_chat_dictate mic button", chatBar.contains("testTag(\"world_chat_dictate\")"))
        assertTrue("WorldChatBar must expose world_chat_dictate_status listening indicator", chatBar.contains("testTag(\"world_chat_dictate_status\")"))
        assertTrue("WorldChatBar must read host.autoSendDictatedChat", chatBar.contains("host.autoSendDictatedChat"))
        assertTrue("SettingsScreen must expose auto-send dictated chat toggle", settings.contains("settings_auto_send_dictated_chat_toggle"))
        assertTrue("AndroidManifest must declare RecognitionService query for Android 11+", manifest.contains("android.speech.RecognitionService"))
    }

    private fun testChatEntry(
        id: Long,
        kind: ChatKind = ChatKind.LOCAL,
        fromId: UUID? = UUID.randomUUID(),
        fromName: String = "Maya Lin",
        text: String = "Hello nearby!",
        outgoing: Boolean = false,
    ): ChatEntry = ChatEntry(
        id = id,
        timestampMs = 1_000L + id,
        kind = kind,
        fromId = fromId,
        fromName = fromName,
        text = text,
        outgoing = outgoing,
    )

    @Test
    fun nearbyChatToastQueueSuppressesPreExistingScrollbackAndQueuesIncomingLocalLines() {
        val queue = NearbyChatToastQueue()
        val scrollback = listOf(
            testChatEntry(id = 1L, fromName = "Old Speaker", text = "Earlier scrollback"),
            testChatEntry(id = 2L, fromName = "Old Speaker 2", text = "More scrollback"),
        )

        // Initial ingest establishes high-water mark without showing toasts for scrollback.
        val onMount = queue.ingest(scrollback, nowMs = 10_000L)
        assertTrue("Pre-existing scrollback must never trigger toasts", onMount.isEmpty())

        // Incoming LOCAL, OBJECT_IM, and SYSTEM messages queue up.
        val localMsg = testChatEntry(id = 3L, kind = ChatKind.LOCAL, fromName = "Maya Lin", text = "Concert starts soon")
        val objectMsg = testChatEntry(id = 4L, kind = ChatKind.OBJECT_IM, fromName = "Fountain Script", text = "Water chimes softly")
        val systemMsg = testChatEntry(id = 5L, kind = ChatKind.SYSTEM, fromId = null, fromName = "System", text = "Region restarted")
        val afterNew = queue.ingest(scrollback + listOf(localMsg, objectMsg, systemMsg), nowMs = 11_000L)

        assertEquals(listOf(3L, 4L, 5L), afterNew.map { it.entry.id })
        assertEquals(19_000L, afterNew.first().expiresAtMs)
    }

    @Test
    fun nearbyChatToastQueueFiltersOutgoingImBlankAndMutedSenders() {
        val queue = NearbyChatToastQueue()
        val mutedSender = UUID.randomUUID()
        val normalSender = UUID.randomUUID()
        val mutedLaterSender = UUID.randomUUID()

        assertTrue(queue.ingest(emptyList(), nowMs = 1_000L).isEmpty())

        val entries = listOf(
            testChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = normalSender, text = "Outgoing", outgoing = true),
            testChatEntry(id = 2L, kind = ChatKind.IM, fromId = normalSender, text = "Private IM"),
            testChatEntry(id = 3L, kind = ChatKind.LOCAL, fromId = mutedSender, text = "Muted message"),
            testChatEntry(id = 4L, kind = ChatKind.LOCAL, fromId = normalSender, text = "   "),
            testChatEntry(id = 5L, kind = ChatKind.LOCAL, fromId = normalSender, fromName = "Devon K", text = "Love the lighting!"),
            testChatEntry(id = 6L, kind = ChatKind.LOCAL, fromId = mutedLaterSender, fromName = "Noisy Bot", text = "Buy now!"),
        )
        val queued = queue.ingest(entries, mutedIds = setOf(mutedSender), nowMs = 2_000L)
        assertEquals(listOf(5L, 6L), queued.map { it.entry.id })

        // Newly muting a sender immediately removes their already-queued toast.
        val afterMute = queue.ingest(entries, mutedIds = setOf(mutedSender, mutedLaterSender), nowMs = 3_000L)
        assertEquals(listOf(5L), afterMute.map { it.entry.id })
    }

    @Test
    fun nearbyChatToastQueueCapsAtThreeMostRecentAndExpiresAfterEightSeconds() {
        val queue = NearbyChatToastQueue()
        assertTrue(queue.ingest(emptyList(), nowMs = 0L).isEmpty())

        val m1 = testChatEntry(id = 1L, fromName = "A", text = "Line 1")
        val m2 = testChatEntry(id = 2L, fromName = "B", text = "Line 2")
        val m3 = testChatEntry(id = 3L, fromName = "C", text = "Line 3")
        val m4 = testChatEntry(id = 4L, fromName = "D", text = "Line 4")

        val after1 = queue.ingest(listOf(m1), nowMs = 1_000L)
        assertEquals(listOf(1L), after1.map { it.entry.id })
        val after2 = queue.ingest(listOf(m1, m2), nowMs = 2_000L)
        assertEquals(listOf(1L, 2L), after2.map { it.entry.id })
        val after3 = queue.ingest(listOf(m1, m2, m3), nowMs = 3_000L)
        assertEquals(listOf(1L, 2L, 3L), after3.map { it.entry.id })
        // 4th message within 8s evicts oldest so only the 3 most recent remain.
        val after4 = queue.ingest(listOf(m1, m2, m3, m4), nowMs = 4_000L)
        assertEquals(listOf(2L, 3L, 4L), after4.map { it.entry.id })

        // Earliest remaining toast (m2, arrived at 2_000ms) expires at 10_000ms.
        assertEquals(6_000L, queue.nextExpiryDelayMs(nowMs = 4_000L))
        assertEquals(listOf(2L, 3L, 4L), queue.pruneExpired(nowMs = 9_999L).map { it.entry.id })
        assertEquals(listOf(3L, 4L), queue.pruneExpired(nowMs = 10_000L).map { it.entry.id })
        assertEquals(listOf(4L), queue.pruneExpired(nowMs = 11_000L).map { it.entry.id })
        assertTrue(queue.pruneExpired(nowMs = 12_000L).isEmpty())
        assertNull(queue.nextExpiryDelayMs(nowMs = 12_000L))
    }

    @Test
    fun nearbyChatToastQueueSuppressesAndClearsWhenFeedOrChatScreenIsVisible() {
        val queue = NearbyChatToastQueue()
        assertTrue(queue.ingest(emptyList(), nowMs = 0L).isEmpty())

        val m1 = testChatEntry(id = 1L, text = "Before open")
        assertEquals(listOf(1L), queue.ingest(listOf(m1), nowMs = 1_000L).map { it.entry.id })

        // Opening the feed or Chat tab clears active toasts and advances high-water mark.
        val m2 = testChatEntry(id = 2L, text = "While feed open")
        assertTrue(queue.ingest(listOf(m1, m2), nowMs = 2_000L, suppress = true).isEmpty())
        assertTrue(queue.activeItems().isEmpty())

        // Closing the feed must not replay messages that arrived while suppressed.
        assertTrue(queue.ingest(listOf(m1, m2), nowMs = 3_000L, suppress = false).isEmpty())

        // Subsequent new message after closing feed queues normally.
        val m3 = testChatEntry(id = 3L, text = "After close")
        assertEquals(listOf(3L), queue.ingest(listOf(m1, m2, m3), nowMs = 4_000L, suppress = false).map { it.entry.id })
    }

    @Test
    fun nearbyChatToastQueueHonorsScaledTimeoutAndUpdatesWithoutReplayingScrollback() {
        val queue = NearbyChatToastQueue(timeoutMs = 20_000L)
        val scrollback = listOf(testChatEntry(id = 10L, text = "Scrollback"))
        assertTrue(queue.ingest(scrollback, nowMs = 1_000L).isEmpty())

        val first = testChatEntry(id = 11L, text = "Hello with 20s timeout")
        val afterFirst = queue.ingest(scrollback + first, nowMs = 2_000L)
        assertEquals(listOf(11L), afterFirst.map { it.entry.id })
        assertEquals(22_000L, afterFirst.single().expiresAtMs)
        assertEquals(listOf(11L), queue.pruneExpired(nowMs = 21_999L).map { it.entry.id })

        // Updating timeout must NOT reset lastSeenId or replay scrollback/first.
        queue.updateTimeoutMs(30_000L)
        val second = testChatEntry(id = 12L, text = "Hello with 30s timeout")
        val afterSecond = queue.ingest(scrollback + first + second, nowMs = 22_000L)
        assertEquals(listOf(12L), afterSecond.map { it.entry.id })
        assertEquals(52_000L, afterSecond.single().expiresAtMs)
        assertEquals(30_000L, queue.nextExpiryDelayMs(nowMs = 22_000L))
    }

    @Test
    fun nearbyChatToastQueueHandlesLongMaxValueWithoutOverflowOrAutoExpiry() {
        val queue = NearbyChatToastQueue(timeoutMs = Long.MAX_VALUE)
        assertTrue(queue.ingest(emptyList(), nowMs = 100_000L).isEmpty())

        val msg = testChatEntry(id = 1L, text = "Persistent accessible toast")
        val queued = queue.ingest(listOf(msg), nowMs = 100_000L)
        assertEquals(listOf(1L), queued.map { it.entry.id })
        assertEquals(Long.MAX_VALUE, queued.single().expiresAtMs)
        assertNull(queue.nextExpiryDelayMs(nowMs = 100_000L))
        assertEquals(listOf(1L), queue.pruneExpired(nowMs = Long.MAX_VALUE - 1L).map { it.entry.id })

        // Opening the mini-feed still clears persistent toasts immediately.
        assertTrue(queue.clear().isEmpty())
        assertTrue(queue.activeItems().isEmpty())
    }

    @Test
    fun unreadBadgeOverlayVisibilityAndReducedMotionBehaveAsSpecified() {
        // Unread badge formatting and showFeed suppression
        assertNull(worldChatUnreadBadgeLabel(localUnreadCount = 0, showFeed = false))
        assertNull(worldChatUnreadBadgeLabel(localUnreadCount = -1, showFeed = false))
        assertEquals("1", worldChatUnreadBadgeLabel(localUnreadCount = 1, showFeed = false))
        assertEquals("3", worldChatUnreadBadgeLabel(localUnreadCount = 3, showFeed = false))
        assertEquals("99", worldChatUnreadBadgeLabel(localUnreadCount = 99, showFeed = false))
        assertEquals("99+", worldChatUnreadBadgeLabel(localUnreadCount = 100, showFeed = false))
        assertNull(worldChatUnreadBadgeLabel(localUnreadCount = 5, showFeed = true))

        // Overlay visibility gate
        val sampleToast = listOf(NearbyChatToastItem(testChatEntry(id = 1L), expiresAtMs = 9_000L))
        assertTrue(shouldShowNearbyChatOverlay(showFeed = false, commandError = null, activeToasts = sampleToast))
        assertFalse(shouldShowNearbyChatOverlay(showFeed = true, commandError = null, activeToasts = sampleToast))
        assertFalse(shouldShowNearbyChatOverlay(showFeed = false, commandError = "Unknown command", activeToasts = sampleToast))
        assertFalse(shouldShowNearbyChatOverlay(showFeed = false, commandError = null, activeToasts = emptyList()))

        // Reduced motion disables enter/exit animations
        assertEquals(EnterTransition.None, resolveNearbyChatOverlayEnterTransition(reducedMotion = true))
        assertEquals(ExitTransition.None, resolveNearbyChatOverlayExitTransition(reducedMotion = true))
        assertNotEquals(EnterTransition.None, resolveNearbyChatOverlayEnterTransition(reducedMotion = false))
        assertNotEquals(ExitTransition.None, resolveNearbyChatOverlayExitTransition(reducedMotion = false))
    }

    @Test
    fun worldChatBarWiresUnreadBadgeOverlayStripReducedMotionAndTalkBackDeduplication() {
        val chatBar = readUiPackageSource()
        val worldChatBarBlock = readUiDeclaration("WorldChatBar")
        val miniFeed = readAppTestSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldChatMiniFeed.kt")
        val stringsWorld = KotlinPackageSourceLookup.readAppSource("feature-social/src/main/res/values/strings.xml")

        assertTrue("WorldChatBar must collect unreadLocalChat", chatBar.contains("host.session.unreadLocalChat.collectAsStateWithLifecycle()"))
        assertFalse("WorldChatBar must not collect aggregate chatUnreadState at root", "host.session.chatUnreadState" in worldChatBarBlock)
        assertFalse("WorldChatBar must not allocate full-history localLines list", "val localLines =" in worldChatBarBlock)
        assertTrue("WorldChatBar must call markLocalChatRead()", chatBar.contains("host.session.markLocalChatRead()"))
        assertTrue("WorldChatBar must format unread badge with formatShellBadgeCount", chatBar.contains("formatShellBadgeCount("))
        assertTrue("WorldChatBar must check rememberReducedMotionEnabled()", chatBar.contains("rememberReducedMotionEnabled()"))
        assertTrue("WorldChatBar must expose world_chat_fading_overlay tag", chatBar.contains("testTag(\"world_chat_fading_overlay\")"))
        assertTrue("WorldChatBar must expose world_chat_history_unread_badge tag", chatBar.contains("testTag(\"world_chat_history_unread_badge\")"))

        // Verify TalkBack deduplication: NearbyChatOverlayStrip must never attach a live region.
        assertTrue(
            "WorldChatMiniFeed must exist in WorldChatMiniFeed.kt",
            miniFeed.contains("fun WorldChatMiniFeed("),
        )
        val stripBody = readUiDeclaration("NearbyChatOverlayStrip")
        assertFalse("NearbyChatOverlayStrip must not use linkpointPoliteStatus", stripBody.contains("linkpointPoliteStatus"))
        assertFalse("NearbyChatOverlayStrip must not use linkpointAssertiveAlert", stripBody.contains("linkpointAssertiveAlert"))
        assertFalse("NearbyChatOverlayStrip must not set liveRegion", stripBody.contains("liveRegion"))

        // Verify localized accessibility strings in strings_world.xml
        assertTrue(stringsWorld.contains("name=\"world_chat_history_show_cd\""))
        assertTrue(stringsWorld.contains("name=\"world_chat_history_hide_cd\""))
        assertTrue(stringsWorld.contains("name=\"world_chat_history_show_unread_cd\""))
        assertTrue(stringsWorld.contains("name=\"world_chat_toast_open_history_action\""))
    }

    @Test
    fun parseViewerSlashCommandSupportsFirestormCommandsBareAndSlashForms() {
        // gth: altitude in bare and slash forms; bare /gth keeps TeleportHome backward compatibility
        assertEquals(SlashCommandAction.TeleportToAltitude(2000f), parseViewerSlashCommand("gth 2000"))
        assertEquals(SlashCommandAction.TeleportToAltitude(2000f), parseViewerSlashCommand("/gth 2000"))
        assertEquals(SlashCommandAction.TeleportToAltitude(0f), parseViewerSlashCommand("GTH 0"))
        assertEquals(SlashCommandAction.TeleportHome, parseViewerSlashCommand("/gth"))

        // gtp: local region coordinates with optional Z
        assertEquals(SlashCommandAction.TeleportLocalCoords(128f, 128f, 30f), parseViewerSlashCommand("gtp 128 128 30"))
        assertEquals(SlashCommandAction.TeleportLocalCoords(128f, 128f, 30f), parseViewerSlashCommand("/gtp 128 128 30"))
        assertEquals(SlashCommandAction.TeleportLocalCoords(64f, 192f, null), parseViewerSlashCommand("gtp 64 192"))
        assertEquals(SlashCommandAction.TeleportLocalCoords(64f, 192f, 45f), parseViewerSlashCommand("gtp 64,192,45"))

        // flr, tp2cam, tph, clrchat
        assertEquals(SlashCommandAction.TeleportToFloor, parseViewerSlashCommand("flr"))
        assertEquals(SlashCommandAction.TeleportToFloor, parseViewerSlashCommand("/flr"))
        assertEquals(SlashCommandAction.TeleportToCamera, parseViewerSlashCommand("tp2cam"))
        assertEquals(SlashCommandAction.TeleportToCamera, parseViewerSlashCommand("/tp2cam"))
        assertEquals(SlashCommandAction.TeleportHome, parseViewerSlashCommand("tph"))
        assertEquals(SlashCommandAction.TeleportHome, parseViewerSlashCommand("/tph"))
        assertEquals(SlashCommandAction.ClearChat, parseViewerSlashCommand("clrchat"))
        assertEquals(SlashCommandAction.ClearChat, parseViewerSlashCommand("/clrchat"))

        // tp2 <resident>
        assertEquals(SlashCommandAction.TeleportToResident("Pal Friendly"), parseViewerSlashCommand("tp2 Pal Friendly"))
        assertEquals(SlashCommandAction.TeleportToResident("Pal Friendly"), parseViewerSlashCommand("/tp2 Pal Friendly"))

        // mapto <region> [x y z]
        assertEquals(
            SlashCommandAction.TeleportDestination("Ahern", 128f, 128f, 25f),
            parseViewerSlashCommand("mapto Ahern"),
        )
        assertEquals(
            SlashCommandAction.TeleportDestination("Sandbox Island", 50f, 60f, 22f),
            parseViewerSlashCommand("mapto Sandbox Island 50 60 22"),
        )
        assertEquals(
            SlashCommandAction.TeleportDestination("Ahern", 100f, 200f, 35f),
            parseViewerSlashCommand("/mapto Ahern/100/200/35"),
        )

        // dd <meters>
        assertEquals(SlashCommandAction.SetDrawDistance(64f), parseViewerSlashCommand("dd 64"))
        assertEquals(SlashCommandAction.SetDrawDistance(256f), parseViewerSlashCommand("/dd 256"))

        // cao <on|off|toggle>
        assertEquals(SlashCommandAction.SetClientAo(AoCommandMode.ON), parseViewerSlashCommand("cao on"))
        assertEquals(SlashCommandAction.SetClientAo(AoCommandMode.OFF), parseViewerSlashCommand("cao OFF"))
        assertEquals(SlashCommandAction.SetClientAo(AoCommandMode.TOGGLE), parseViewerSlashCommand("/cao toggle"))

        // calc <expression>
        assertEquals(
            SlashCommandAction.EvaluateMath("2+2*3", 8.0, "8"),
            parseViewerSlashCommand("calc 2+2*3"),
        )
        assertEquals(
            SlashCommandAction.EvaluateMath("(2+3)*4", 20.0, "20"),
            parseViewerSlashCommand("/calc (2+3)*4"),
        )

        // Normal local chat phrases remain channel 0 chat
        assertEquals(
            SlashCommandAction.SendChat("hello everyone", LocalChatRange.SAY.chatType, 0),
            parseViewerSlashCommand("hello everyone"),
        )
        assertEquals(
            SlashCommandAction.SendChat("stop that", LocalChatRange.SAY.chatType, 0),
            parseViewerSlashCommand("stop that"),
        )
    }

    @Test
    fun parseViewerSlashCommandRespectsCommandLineToggleOff() {
        val bareCommands = listOf(
            "gth 2000",
            "gtp 128 128 30",
            "flr",
            "tp2cam",
            "tp2 Pal",
            "tph",
            "mapto Ahern",
            "dd 64",
            "cao off",
            "clrchat",
            "calc 2+2",
            "gth abc",
            "dd -10",
        )
        for (cmd in bareCommands) {
            assertEquals(
                "Expected SendChat when command line is disabled for '$cmd'",
                SlashCommandAction.SendChat(cmd, LocalChatRange.SAY.chatType, 0),
                parseViewerSlashCommand(cmd, commandLineEnabled = false),
            )
            assertNull(
                "Expected no validation error when command line is disabled for '$cmd'",
                validateSlashCommandError(cmd, commandLineEnabled = false),
            )
            assertFalse(
                "Expected bare '$cmd' not to be treated as command input when disabled",
                isViewerChatBarCommandInput(cmd, commandLineEnabled = false),
            )
        }

        // Slash-prefixed commands still work when bare command line is disabled
        assertEquals(
            SlashCommandAction.TeleportToAltitude(2000f),
            parseViewerSlashCommand("/gth 2000", commandLineEnabled = false),
        )
        assertEquals(
            SlashCommandAction.TeleportHome,
            parseViewerSlashCommand("/gth", commandLineEnabled = false),
        )
        assertEquals(
            SlashCommandAction.SetDrawDistance(64f),
            parseViewerSlashCommand("/dd 64", commandLineEnabled = false),
        )
        assertEquals(
            SlashCommandAction.TeleportToCamera,
            parseViewerSlashCommand("/tp2cam", commandLineEnabled = false),
        )
        assertEquals(
            SlashCommandAction.SetClientAo(AoCommandMode.OFF),
            parseViewerSlashCommand("/cao off", commandLineEnabled = false),
        )
        assertTrue(isViewerChatBarCommandInput("/gth 2000", commandLineEnabled = false))
    }

    @Test
    fun malformedFirestormCommandsReturnNullAndValidationErrorWithoutLeakingToChat() {
        val malformed = listOf(
            "gth",
            "gth abc",
            "gth -10",
            "/gth abc",
            "gtp",
            "gtp 128",
            "gtp a b c",
            "flr now",
            "tp2cam extra",
            "tp2",
            "tph now",
            "mapto",
            "mapto 128 128",
            "dd",
            "dd -10",
            "dd 0",
            "dd far",
            "/dd -10",
            "cao",
            "cao maybe",
            "clrchat all",
            "calc",
            "calc 1/0",
            "calc 2+*3",
            "calc Runtime.getRuntime()",
        )
        for (input in malformed) {
            assertNull("Malformed '$input' must not parse into an action or SendChat", parseViewerSlashCommand(input))
            assertNotNull("Malformed '$input' must return an inline validation error", validateSlashCommandError(input))
            assertTrue("Malformed '$input' must be excluded from translation preview", isViewerChatBarCommandInput(input))
        }
    }

    @Test
    fun safeMathExpressionEvaluatorHandlesArithmeticAndRejectsUnsafeInput() {
        assertEquals(MathEvalResult.Success(8.0, "8"), SafeMathExpressionEvaluator.evaluate("2+2*3"))
        assertEquals(MathEvalResult.Success(12.0, "12"), SafeMathExpressionEvaluator.evaluate("(2 + 2) * 3"))
        assertEquals(MathEvalResult.Success(2.5, "2.5"), SafeMathExpressionEvaluator.evaluate("5 / 2"))
        assertEquals(MathEvalResult.Success(-3.0, "-3"), SafeMathExpressionEvaluator.evaluate("-5 + 2"))
        assertEquals(MathEvalResult.Success(256.0, "256"), SafeMathExpressionEvaluator.evaluate("2^8"))
        assertEquals(MathEvalResult.Success(1.0, "1"), SafeMathExpressionEvaluator.evaluate("10 % 3"))
        assertEquals(MathEvalResult.Success(0.0, "0"), SafeMathExpressionEvaluator.evaluate("0 * -5"))

        assertTrue(SafeMathExpressionEvaluator.evaluate("1 / 0") is MathEvalResult.Error)
        assertTrue(SafeMathExpressionEvaluator.evaluate("5 % 0") is MathEvalResult.Error)
        assertTrue(SafeMathExpressionEvaluator.evaluate("(2 + 3") is MathEvalResult.Error)
        assertTrue(SafeMathExpressionEvaluator.evaluate("()") is MathEvalResult.Error)
        assertTrue(SafeMathExpressionEvaluator.evaluate("Math.sin(1)") is MathEvalResult.Error)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun dispatchChatOrSlashCommandExecutesFirestormCommandsAndRespectsToggle() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-firestorm-cmd-test").toFile()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
        try {
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Firestorm Tester", "local", deviceId = "dev-fs-cmd"))
                session.connect(login)

                val sentChats = mutableListOf<Triple<String, Int, Int>>()
                val sendRecorder: (String, Int, Int) -> Unit = { msg, type, ch -> sentChats += Triple(msg, type, ch) }

                // gth 2000 & clamping to 4096
                val gthOk = dispatchChatOrSlashCommandResult(session, "gth 2000", onSendChat = sendRecorder)
                assertEquals(SlashCommandDispatchResult.Status("Teleporting to altitude 2000 m"), gthOk)
                val gthClamped = dispatchChatOrSlashCommandResult(session, "gth 9999", onSendChat = sendRecorder)
                assertEquals(SlashCommandDispatchResult.Status("Teleporting to altitude 4096 m"), gthClamped)

                // gtp 128 128 30
                val gtpOk = dispatchChatOrSlashCommandResult(session, "gtp 128 128 30", onSendChat = sendRecorder)
                assertEquals(SlashCommandDispatchResult.Status("Teleporting to 128, 128, 30"), gtpOk)

                // flr: error when heightmap not loaded, status when heightmap patch present
                session.heightmap.clear()
                val flrMissing = dispatchChatOrSlashCommandResult(session, "flr", onSendChat = sendRecorder)
                assertTrue(flrMissing is SlashCommandDispatchResult.Error)
                assertFalse(flrMissing.clearInput)

                val curPos = session.agentPosition.value ?: Vec3(128f, 128f, 30f)
                val patchX = curPos.x.toInt().coerceIn(0, 255) / 16
                val patchY = curPos.y.toInt().coerceIn(0, 255) / 16
                session.heightmap.put(TerrainPatch(patchX, patchY, FloatArray(16 * 16) { 24.5f }))
                val flrOk = dispatchChatOrSlashCommandResult(session, "flr", onSendChat = sendRecorder)
                assertEquals(SlashCommandDispatchResult.Status("Teleporting to ground (24 m)"), flrOk)

                // tp2cam: error when unavailable, status when camera eye provided
                val camUnavailable = dispatchChatOrSlashCommandResult(
                    session,
                    "tp2cam",
                    onSendChat = sendRecorder,
                    cameraEyeProvider = { null },
                )
                assertTrue(camUnavailable is SlashCommandDispatchResult.Error)
                assertFalse(camUnavailable.clearInput)

                val camOk = dispatchChatOrSlashCommandResult(
                    session,
                    "tp2cam",
                    onSendChat = sendRecorder,
                    cameraEyeProvider = { Vec3(100f, 150f, 80f) },
                )
                assertEquals(SlashCommandDispatchResult.Status("Teleporting to camera (100, 150, 80)"), camOk)

                // tp2: unmatched resident returns Error and preserves input
                val tp2Missing = dispatchChatOrSlashCommandResult(session, "tp2 MissingResident", onSendChat = sendRecorder)
                assertTrue(tp2Missing is SlashCommandDispatchResult.Error)
                assertFalse(tp2Missing.clearInput)

                // tph -> TeleportHome
                val tphOk = dispatchChatOrSlashCommandResult(session, "tph", onSendChat = sendRecorder)
                assertEquals(SlashCommandDispatchResult.Status("Teleporting home"), tphOk)

                // dd -> clamps to supported viewer range (32..512 m)
                var recordedDd = -1f
                val ddOk = dispatchChatOrSlashCommandResult(
                    session,
                    "dd 64",
                    onSendChat = sendRecorder,
                    onSetDrawDistance = { meters ->
                        recordedDd = meters
                        meters
                    },
                )
                assertEquals(64f, recordedDd, 0.01f)
                assertEquals(SlashCommandDispatchResult.Status("Draw distance set to 64 m"), ddOk)

                val ddClampedHigh = dispatchChatOrSlashCommandResult(
                    session,
                    "dd 2048",
                    onSendChat = sendRecorder,
                    onSetDrawDistance = { meters ->
                        recordedDd = meters
                        meters
                    },
                )
                assertEquals(512f, recordedDd, 0.01f)
                assertEquals(SlashCommandDispatchResult.Status("Draw distance set to 512 m"), ddClampedHigh)

                // cao on / off / toggle
                var aoState = false
                val aoHandler: (AoCommandMode) -> Boolean = { mode ->
                    aoState = when (mode) {
                        AoCommandMode.ON -> true
                        AoCommandMode.OFF -> false
                        AoCommandMode.TOGGLE -> !aoState
                    }
                    aoState
                }
                assertEquals(
                    SlashCommandDispatchResult.Status("Client AO enabled"),
                    dispatchChatOrSlashCommandResult(session, "cao on", onSendChat = sendRecorder, onSetAoEnabled = aoHandler),
                )
                assertTrue(aoState)
                assertEquals(
                    SlashCommandDispatchResult.Status("Client AO disabled"),
                    dispatchChatOrSlashCommandResult(session, "cao off", onSendChat = sendRecorder, onSetAoEnabled = aoHandler),
                )
                assertFalse(aoState)
                assertEquals(
                    SlashCommandDispatchResult.Status("Client AO enabled"),
                    dispatchChatOrSlashCommandResult(session, "cao toggle", onSendChat = sendRecorder, onSetAoEnabled = aoHandler),
                )
                assertTrue(aoState)

                // clrchat invokes clear callback
                var cleared = false
                val clrOk = dispatchChatOrSlashCommandResult(
                    session,
                    "clrchat",
                    onSendChat = sendRecorder,
                    onClearChat = { cleared = true },
                )
                assertTrue(cleared)
                assertEquals(SlashCommandDispatchResult.Status("Chat history cleared"), clrOk)

                // calc appends local system message and returns Status
                val calcOk = dispatchChatOrSlashCommandResult(session, "calc 2+2*3", onSendChat = sendRecorder)
                assertEquals(SlashCommandDispatchResult.Status("2+2*3 = 8"), calcOk)
                assertTrue(
                    "Expected calc result to be appended as a local system message",
                    session.chat.value.any { it.kind == ChatKind.SYSTEM && it.text == "2+2*3 = 8" },
                )

                // Malformed command does not send to channel 0
                val badCmd = dispatchChatOrSlashCommandResult(session, "gth abc", onSendChat = sendRecorder)
                assertEquals(SlashCommandDispatchResult.Ignored, badCmd)
                assertTrue("No Firestorm command should have leaked to channel 0", sentChats.isEmpty())

                // When commandLineEnabled is false, bare Firestorm command sends as normal channel 0 chat
                val bareDisabled = dispatchChatOrSlashCommandResult(
                    session,
                    "gth 2000",
                    commandLineEnabled = false,
                    onSendChat = sendRecorder,
                )
                assertEquals(SlashCommandDispatchResult.ChatSent, bareDisabled)
                assertEquals(listOf(Triple("gth 2000", LocalChatRange.SAY.chatType, 0)), sentChats)

                session.logout()
            }
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun worldChatBarSurfaceBorderSuppressesBottomDockBorderOnlyWhenFrostedGlassIsActive() {
        val sampleBorder = BorderStroke(1.dp, Color(0xFF8899AA))

        assertNull(
            "LIQUID_GLASS chat bar must omit caller Surface border when glass is active",
            worldChatBarSurfaceBorder(NavChrome.LIQUID_GLASS, glassEnabled = true, border = sampleBorder),
        )
        assertEquals(
            "LIQUID_GLASS chat bar must restore Surface border when glass is disabled",
            sampleBorder,
            worldChatBarSurfaceBorder(NavChrome.LIQUID_GLASS, glassEnabled = false, border = sampleBorder),
        )
        assertNull(
            "ORBITAL_HUD chat bar must omit caller Surface border when glass is active",
            worldChatBarSurfaceBorder(NavChrome.ORBITAL_HUD, glassEnabled = true, border = sampleBorder),
        )
        assertEquals(
            "ORBITAL_HUD chat bar must restore Surface border when glass is disabled",
            sampleBorder,
            worldChatBarSurfaceBorder(NavChrome.ORBITAL_HUD, glassEnabled = false, border = sampleBorder),
        )
        assertNull(
            "BOTTOM_DOCK chat bar must omit duplicate Surface border while frosted shader backdrop is active",
            worldChatBarSurfaceBorder(NavChrome.BOTTOM_DOCK, glassEnabled = true, border = sampleBorder),
        )
        assertEquals(
            "BOTTOM_DOCK chat bar must restore 1.dp Surface border when glass is disabled",
            sampleBorder,
            worldChatBarSurfaceBorder(NavChrome.BOTTOM_DOCK, glassEnabled = false, border = sampleBorder),
        )
        assertNull(
            "PSP_XMB chat bar must omit duplicate Surface border while frosted shader backdrop is active",
            worldChatBarSurfaceBorder(NavChrome.PSP_XMB, glassEnabled = true, border = sampleBorder),
        )
        assertEquals(
            "PSP_XMB chat bar must restore Surface border when glass is disabled",
            sampleBorder,
            worldChatBarSurfaceBorder(NavChrome.PSP_XMB, glassEnabled = false, border = sampleBorder),
        )
        assertEquals(
            "Non-frosted chrome must preserve its Surface border",
            sampleBorder,
            worldChatBarSurfaceBorder(NavChrome.BRUTALIST, glassEnabled = true, border = sampleBorder),
        )
        for (frostedChrome in listOf(
            NavChrome.LIQUID_GLASS,
            NavChrome.ORBITAL_HUD,
            NavChrome.BOTTOM_DOCK,
            NavChrome.PSP_XMB,
        )) {
            assertEquals(
                "$frostedChrome chat bar must retain Surface border in High Contrast even when glass is enabled",
                sampleBorder,
                worldChatBarSurfaceBorder(
                    navChrome = frostedChrome,
                    glassEnabled = true,
                    border = sampleBorder,
                    highContrast = true,
                ),
            )
        }
    }

    @Test
    fun frutigerAeroChatBarUsesSinglePassPanelGlossAndPreservesFocusBorder() {
        val palette = Palettes.ALL.first()
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val colorScheme = buildLinkpointColorScheme(palette, aeroPack)
        val aeroLook = LookResolver.resolve(
            aeroPack,
            colorScheme,
            buildLinkpointExtraColors(palette, aeroPack),
        )

        // Unfocused + glass enabled: panelShape (18dp) aligns with ThemedSurface PANEL gloss and omits outer border.
        val unfocusedAero = resolveWorldChatBarSurfaceConfig(
            navChrome = aeroPack.navChrome,
            look = aeroLook,
            inputFocused = false,
            glassEnabled = true,
        )
        assertEquals(aeroLook.panelShape, unfocusedAero.shape)
        assertNotEquals(Color.Transparent, unfocusedAero.containerColor)
        assertNull(unfocusedAero.border)
        val unfocusedPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = aeroLook.surfaceTreatment,
            colorScheme = colorScheme,
            glassEnabled = true,
            resolvedContainerColor = unfocusedAero.containerColor,
            defaultBorder = aeroLook.panelBorder,
            callerBorder = unfocusedAero.border,
            useDefaultBorder = false,
        )
        assertTrue(unfocusedPolicy.useShaderBackdrop)
        assertEquals(Color.Transparent, unfocusedPolicy.surfaceColor)
        assertNull(unfocusedPolicy.surfaceBorder)

        // Focused + glass enabled: keeps look.inputFocusedBorder for WCAG 2.2 AA keyboard focus visibility.
        val focusedAero = resolveWorldChatBarSurfaceConfig(
            navChrome = aeroPack.navChrome,
            look = aeroLook,
            inputFocused = true,
            glassEnabled = true,
        )
        assertEquals(aeroLook.panelShape, focusedAero.shape)
        assertEquals(aeroLook.borderStroke(color = aeroLook.inputFocusedBorder), focusedAero.border)
        val focusedPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = aeroLook.surfaceTreatment,
            colorScheme = colorScheme,
            glassEnabled = true,
            resolvedContainerColor = focusedAero.containerColor,
            defaultBorder = aeroLook.panelBorder,
            callerBorder = focusedAero.border,
            useDefaultBorder = false,
        )
        assertTrue(focusedPolicy.useShaderBackdrop)
        assertEquals(Color.Transparent, focusedPolicy.surfaceColor)
        assertNull(focusedPolicy.surfaceBorder)
        assertEquals((focusedAero.border?.brush as? SolidColor)?.value, focusedPolicy.glossRimBorderColor)

        // Glass disabled: falls back to non-shader container and preserves unfocused/focused borders.
        val noGlassAero = resolveWorldChatBarSurfaceConfig(
            navChrome = aeroPack.navChrome,
            look = aeroLook,
            inputFocused = false,
            glassEnabled = false,
        )
        assertEquals(aeroLook.borderStroke(color = aeroLook.inputUnfocusedBorder), noGlassAero.border)
        val noGlassPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = aeroLook.surfaceTreatment,
            colorScheme = colorScheme,
            glassEnabled = false,
            resolvedContainerColor = noGlassAero.containerColor,
            defaultBorder = aeroLook.panelBorder,
            callerBorder = noGlassAero.border,
            useDefaultBorder = false,
        )
        assertFalse(noGlassPolicy.useShaderBackdrop)
        assertEquals(noGlassAero.containerColor.copy(alpha = 1f), noGlassPolicy.surfaceColor)
        assertEquals(noGlassAero.border, noGlassPolicy.surfaceBorder)

        // Non-Aero packs keep their expected shape, container, and frosted/fallback border behavior.
        val liquidGlassPack = LayoutPacks.LIQUID_GLASS
        val liquidGlassLook = LookResolver.resolve(
            liquidGlassPack,
            buildLinkpointColorScheme(palette, liquidGlassPack),
            buildLinkpointExtraColors(palette, liquidGlassPack),
        )
        val liquidGlassConfig = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.LIQUID_GLASS,
            look = liquidGlassLook,
            inputFocused = true,
            glassEnabled = true,
        )
        assertEquals(CircleShape, liquidGlassConfig.shape)
        assertEquals(Color.Transparent, liquidGlassConfig.containerColor)
        assertNull(liquidGlassConfig.border)
        assertFalse(liquidGlassConfig.applySurfaceTreatment)
        assertEquals(liquidGlassLook.liquidGlassForeground, liquidGlassConfig.contentColor)
        assertEquals(liquidGlassLook.inputFocusedBorder, liquidGlassConfig.liquidGlassBorderColor)

        val orbitalPack = LayoutPacks.ORBITAL
        val orbitalLook = LookResolver.resolve(
            orbitalPack,
            buildLinkpointColorScheme(palette, orbitalPack),
            buildLinkpointExtraColors(palette, orbitalPack),
        )
        val orbitalGlassConfig = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.ORBITAL_HUD,
            look = orbitalLook,
            inputFocused = true,
            glassEnabled = true,
        )
        assertEquals(CircleShape, orbitalGlassConfig.shape)
        assertEquals(Color.Transparent, orbitalGlassConfig.containerColor)
        assertNull(orbitalGlassConfig.border)
        assertFalse(orbitalGlassConfig.applySurfaceTreatment)
        assertEquals(orbitalLook.liquidGlassForeground, orbitalGlassConfig.contentColor)
        assertEquals(orbitalLook.inputFocusedBorder, orbitalGlassConfig.liquidGlassBorderColor)

        val orbitalNoGlassConfig = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.ORBITAL_HUD,
            look = orbitalLook,
            inputFocused = true,
            glassEnabled = false,
        )
        assertEquals(orbitalLook.inputShape, orbitalNoGlassConfig.shape)
        assertNotEquals(Color.Transparent, orbitalNoGlassConfig.containerColor)
        assertEquals(orbitalLook.borderStroke(color = orbitalLook.inputFocusedBorder), orbitalNoGlassConfig.border)
        assertTrue(orbitalNoGlassConfig.applySurfaceTreatment)
        assertNull(orbitalNoGlassConfig.contentColor)
        assertNull(orbitalNoGlassConfig.liquidGlassBorderColor)

        val dockPack = LayoutPacks.POLISHED
        val dockLook = LookResolver.resolve(
            dockPack,
            buildLinkpointColorScheme(palette, dockPack),
            buildLinkpointExtraColors(palette, dockPack),
        )
        val dockGlassUnfocusedConfig = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.BOTTOM_DOCK,
            look = dockLook,
            inputFocused = false,
            glassEnabled = true,
        )
        assertEquals(CircleShape, dockGlassUnfocusedConfig.shape)
        assertEquals(Color.Transparent, dockGlassUnfocusedConfig.containerColor)
        assertNull(dockGlassUnfocusedConfig.border)
        assertFalse(dockGlassUnfocusedConfig.applySurfaceTreatment)
        assertEquals(dockLook.liquidGlassForeground, dockGlassUnfocusedConfig.contentColor)
        assertNull(dockGlassUnfocusedConfig.liquidGlassBorderColor)

        val dockGlassFocusedConfig = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.BOTTOM_DOCK,
            look = dockLook,
            inputFocused = true,
            glassEnabled = true,
        )
        assertEquals(CircleShape, dockGlassFocusedConfig.shape)
        assertEquals(Color.Transparent, dockGlassFocusedConfig.containerColor)
        assertNull(dockGlassFocusedConfig.border)
        assertFalse(dockGlassFocusedConfig.applySurfaceTreatment)
        assertEquals(dockLook.liquidGlassForeground, dockGlassFocusedConfig.contentColor)
        assertEquals(dockLook.inputFocusedBorder, dockGlassFocusedConfig.liquidGlassBorderColor)

        val dockNoGlassConfig = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.BOTTOM_DOCK,
            look = dockLook,
            inputFocused = false,
            glassEnabled = false,
        )
        assertEquals(dockLook.inputShape, dockNoGlassConfig.shape)
        assertNotEquals(Color.Transparent, dockNoGlassConfig.containerColor)
        assertEquals(1f, dockNoGlassConfig.containerColor.alpha, 0.001f)
        assertEquals(dockLook.borderStroke(color = dockLook.inputUnfocusedBorder), dockNoGlassConfig.border)
        assertTrue(dockNoGlassConfig.applySurfaceTreatment)
        assertNull(dockNoGlassConfig.contentColor)
        assertNull(dockNoGlassConfig.liquidGlassBorderColor)

        val skeuoPack = LayoutPacks.SKEUOMORPH
        val skeuoLook = LookResolver.resolve(
            skeuoPack,
            buildLinkpointColorScheme(palette, skeuoPack),
            buildLinkpointExtraColors(palette, skeuoPack),
        )
        val skeuoUnfocused = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.SKEUOMORPH,
            look = skeuoLook,
            inputFocused = false,
            glassEnabled = true,
        )
        assertEquals(skeuoLook.inputShape, skeuoUnfocused.shape)
        assertEquals(skeuoLook.panelSurface, skeuoUnfocused.containerColor)
        assertEquals(
            skeuoLook.borderStroke(color = skeuoLook.controlBorder, width = skeuoLook.controlBorderWidth.coerceAtLeast(1.dp)),
            skeuoUnfocused.border,
        )
        val skeuoFocused = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.SKEUOMORPH,
            look = skeuoLook,
            inputFocused = true,
            glassEnabled = true,
        )
        assertEquals(
            skeuoLook.borderStroke(color = skeuoLook.inputFocusedBorder, width = skeuoLook.controlBorderWidth.coerceAtLeast(1.dp)),
            skeuoFocused.border,
        )
    }

    @Test
    fun frutigerAeroWorldChatAndToastsDelegateSinglePassGlossToThemedSurface() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val chrome = LookResolver.worldChatChromeFor(aeroPack.navChrome)
        assertEquals(WorldChatBarChromeStyle.FRUTIGER_AERO_GLOSS, chrome.barChromeStyle)
        assertEquals(NearbyChatToastChromeStyle.FRUTIGER_AERO_GLOSS, chrome.toastChromeStyle)

        // Both overlays must delegate Aero gloss exclusively to ThemedSurface (no stacked outer modifier).
        assertTrue(
            "WorldChatBar FRUTIGER_AERO_GLOSS must delegate gloss to ThemedSurface",
            worldChatBarChromeDelegatesToSurfaceTreatment(chrome.barChromeStyle),
        )
        assertTrue(
            "NearbyChatOverlayStrip FRUTIGER_AERO_GLOSS must delegate gloss to ThemedSurface",
            nearbyChatToastChromeDelegatesToSurfaceTreatment(chrome.toastChromeStyle),
        )
        assertTrue(
            "NearbyChatOverlayStrip must keep applySurfaceTreatment enabled under FRUTIGER_AERO",
            resolveNearbyChatToastApplySurfaceTreatment(aeroPack.navChrome),
        )
        assertFalse(
            "NearbyChatOverlayStrip must keep applySurfaceTreatment disabled under SKEUOMORPH",
            resolveNearbyChatToastApplySurfaceTreatment(NavChrome.SKEUOMORPH),
        )
        assertFalse(
            "NearbyChatOverlayStrip must disable inner surface treatment for active PSP_XMB frosted toasts",
            resolveNearbyChatToastApplySurfaceTreatment(NavChrome.PSP_XMB, glassEnabled = true),
        )
        assertTrue(
            "NearbyChatOverlayStrip must restore surface treatment for PSP_XMB toasts when glass is disabled",
            resolveNearbyChatToastApplySurfaceTreatment(NavChrome.PSP_XMB, glassEnabled = false),
        )

        val expectedToastAlphas = listOf(0.88f, 0.80f, 0.72f)
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val look = LookResolver.resolve(aeroPack, cs, extra)
            val glossHighlight = ColorContrast.specularHighlightFor(cs, extra)
            val panelBase = look.panelSurface.copy(alpha = 1f)
            val panelGlossed = ColorContrast.aeroGlossCompositedSurface(
                base = panelBase,
                highlight = glossHighlight,
            )
            val tag = "${palette.key}x${aeroPack.key}"

            for (glassEnabled in listOf(true, false)) {
                for (inputFocused in listOf(false, true)) {
                    val config = resolveWorldChatBarSurfaceConfig(
                        navChrome = aeroPack.navChrome,
                        look = look,
                        inputFocused = inputFocused,
                        glassEnabled = glassEnabled,
                    )
                    assertTrue("$tag chat bar must keep applySurfaceTreatment=true", config.applySurfaceTreatment)
                    assertEquals("$tag chat bar must keep panelShape", look.panelShape, config.shape)
                    if (glassEnabled) {
                        assertEquals("$tag chat bar must preserve translucent panelSurface", look.panelSurface, config.containerColor)
                        if (inputFocused) {
                            assertEquals(
                                "$tag focused chat bar must keep inputFocusedBorder (drawRim=false)",
                                look.borderStroke(color = look.inputFocusedBorder),
                                config.border,
                            )
                        } else {
                            assertNull(
                                "$tag unfocused chat bar must omit border so ThemedSurface draws one Aero rim",
                                config.border,
                            )
                        }
                    } else {
                        assertEquals(
                            "$tag glass-off chat bar must fall back to opaque panelSurface",
                            look.panelSurface.copy(alpha = 1f),
                            config.containerColor,
                        )
                        val expectedBorder = look.borderStroke(
                            color = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
                        )
                        assertEquals("$tag glass-off chat bar must preserve focus/unfocused border", expectedBorder, config.border)
                    }

                    val (_, policy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = glassEnabled,
                        role = ThemedSurfaceRole.PANEL,
                        shape = config.shape,
                        containerColor = config.containerColor,
                        border = config.border,
                        useDefaultBorder = false,
                        shadowElevation = null,
                        allowSurfaceTreatment = config.applySurfaceTreatment,
                    )
                    assertEquals(
                        "$tag chat bar ThemedSurface shader backdrop must match glassEnabled=$glassEnabled",
                        glassEnabled,
                        policy.useShaderBackdrop,
                    )
                    if (glassEnabled) {
                        assertNull("$tag glass-on chat bar routes solid border to glossRimBorderColor", policy.surfaceBorder)
                        assertEquals(
                            "$tag glass-on chat bar glossRimBorderColor must match config",
                            (config.border?.brush as? SolidColor)?.value,
                            policy.glossRimBorderColor,
                        )
                    } else {
                        assertEquals("$tag chat bar ThemedSurface border must match config", config.border, policy.surfaceBorder)
                    }
                }

                // Nearby chat toast pills: every age tier stays >= 0.7f so ThemedSurface runs the single rounded shader pass.
                expectedToastAlphas.forEachIndexed { ageFromNewest, expectedAlpha ->
                    val alpha = resolveNearbyChatToastSurfaceAlpha(
                        pack = aeroPack,
                        look = look,
                        ageFromNewest = ageFromNewest,
                    )
                    assertEquals("$tag toast tier $ageFromNewest alpha", expectedAlpha, alpha, 0.0001f)
                    assertTrue(
                        "$tag toast tier $ageFromNewest alpha ($alpha) must stay >= 0.7f for rounded shader backdrop",
                        alpha >= 0.7f,
                    )
                    val pillContainerColor = look.panelSurface.copy(alpha = alpha)
                    val borderAlpha = when (ageFromNewest) {
                        0 -> 0.55f
                        1 -> 0.42f
                        else -> 0.30f
                    }
                    val pillBorder = resolveNearbyChatToastBorder(
                        pack = aeroPack,
                        look = look,
                        borderAlpha = borderAlpha,
                        surfaceBackground = pillContainerColor,
                    )
                    assertNotNull(
                        "$tag bordered toast tier $ageFromNewest must supply a border so ThemedSurface sets drawRim=false",
                        pillBorder,
                    )

                    val (_, toastPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = glassEnabled,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.chipShape,
                        containerColor = pillContainerColor,
                        border = pillBorder,
                        useDefaultBorder = false,
                        shadowElevation = null,
                        allowSurfaceTreatment = resolveNearbyChatToastApplySurfaceTreatment(aeroPack.navChrome),
                    )
                    assertEquals(
                        "$tag toast tier $ageFromNewest ThemedSurface shader backdrop must match glassEnabled=$glassEnabled",
                        glassEnabled,
                        toastPolicy.useShaderBackdrop,
                    )
                    val suppliedBorder = requireNotNull(pillBorder)
                    val contrastToken = look.borderStroke(
                        color = (suppliedBorder.brush as SolidColor).value,
                        width = suppliedBorder.width,
                        containerColor = pillContainerColor,
                        clampOpaque = true,
                    )
                    val displayedBackground = pillContainerColor.compositeOver(cs.surface)
                    val expectedBorder = look.borderStroke(
                        color = (contrastToken.brush as SolidColor).value,
                        width = contrastToken.width,
                        containerColor = displayedBackground,
                        clampOpaque = true,
                    )
                    val renderedColor = if (glassEnabled) {
                        assertNull("$tag toast tier $ageFromNewest glass-on routes solid border to glossRimBorderColor", toastPolicy.surfaceBorder)
                        assertEquals(
                            "$tag toast tier $ageFromNewest glossRimBorderColor",
                            (expectedBorder.brush as SolidColor).value,
                            toastPolicy.glossRimBorderColor,
                        )
                        requireNotNull(toastPolicy.glossRimBorderColor)
                    } else {
                        assertEquals("$tag toast tier $ageFromNewest border", expectedBorder, toastPolicy.surfaceBorder)
                        (requireNotNull(toastPolicy.surfaceBorder).brush as SolidColor).value
                    }
                    assertTrue(
                        "$tag toast tier $ageFromNewest rendered border must meet 3.0:1 contrast",
                        ColorContrast.compositedContrastRatio(renderedColor, displayedBackground) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // WCAG 2.2 AA contrast verification against both base and peak-glossed panelSurface.
                val barColors = resolveWorldChatBarContentColors(cs, look, extra, glassEnabled = glassEnabled)
                val toastColors = resolveNearbyChatToastColors(cs, look, extra, glassEnabled = glassEnabled)
                for (bg in listOf(panelBase, panelGlossed)) {
                    assertTrue(
                        "$tag inputText contrast < 4.5:1",
                        ColorContrast.contrastRatio(barColors.inputText, bg) >= ColorContrast.WCAG_AA_TEXT - 0.01,
                    )
                    assertTrue(
                        "$tag placeholder contrast < 4.5:1",
                        ColorContrast.contrastRatio(barColors.placeholder, bg) >= ColorContrast.WCAG_AA_TEXT - 0.01,
                    )
                    assertTrue(
                        "$tag activeIcon contrast < 3.0:1",
                        ColorContrast.contrastRatio(barColors.activeIcon, bg) >= ColorContrast.WCAG_AA_CHROME - 0.01,
                    )
                    assertTrue(
                        "$tag inactiveIcon contrast < 3.0:1",
                        ColorContrast.contrastRatio(barColors.inactiveIcon, bg) >= ColorContrast.WCAG_AA_CHROME - 0.01,
                    )
                    assertTrue(
                        "$tag toast body contrast < 4.5:1",
                        ColorContrast.contrastRatio(toastColors.body, bg) >= ColorContrast.WCAG_AA_TEXT - 0.01,
                    )
                    assertTrue(
                        "$tag toast sender contrast < 4.5:1",
                        ColorContrast.contrastRatio(toastColors.sender, bg) >= ColorContrast.WCAG_AA_TEXT - 0.01,
                    )
                }
            }
        }
    }

    @Test
    fun retroBevelWorldChatAndToastsDelegateSinglePassBevelToThemedSurface() {
        val cases = listOf(
            Triple(LayoutPacks.WIN95, 2.dp, true),
            Triple(LayoutPacks.WINAMP, 1.25.dp, false),
        )
        val palette = Palettes.ALL.first()

        assertEquals(NavChrome.WIN95_CLASSIC, LayoutPacks.WIN95.navChrome)
        assertEquals(NavChrome.WINAMP_CLASSIC, LayoutPacks.WINAMP.navChrome)

        for ((pack, expectedThickness, expectedDoubleBevel) in cases) {
            val chrome = LookResolver.worldChatChromeFor(pack.navChrome)
            assertEquals(
                "${pack.key} WorldChatBar must use BEVEL_3D chrome",
                WorldChatBarChromeStyle.BEVEL_3D,
                chrome.barChromeStyle,
            )
            assertEquals(
                "${pack.key} NearbyChatOverlayStrip must use BEVEL_3D toast chrome",
                NearbyChatToastChromeStyle.BEVEL_3D,
                chrome.toastChromeStyle,
            )

            // Both overlays must delegate retro bevel exclusively to ThemedSurface (no stacked outer modifier).
            assertTrue(
                "${pack.key} WorldChatBar BEVEL_3D must delegate bevel to ThemedSurface",
                worldChatBarChromeDelegatesToSurfaceTreatment(chrome.barChromeStyle),
            )
            assertTrue(
                "${pack.key} NearbyChatOverlayStrip BEVEL_3D must delegate bevel to ThemedSurface",
                nearbyChatToastChromeDelegatesToSurfaceTreatment(chrome.toastChromeStyle),
            )
            assertTrue(
                "${pack.key} NearbyChatOverlayStrip must keep applySurfaceTreatment enabled",
                resolveNearbyChatToastApplySurfaceTreatment(pack.navChrome),
            )

            val retroBevel = LookResolver.retroControlBevelFor(pack)
            assertTrue("${pack.key} retro bevel must remain enabled", retroBevel.enabled)
            assertEquals("${pack.key} retro bevel thickness", expectedThickness, retroBevel.thickness)
            assertEquals("${pack.key} retro bevel doubleBevel", expectedDoubleBevel, retroBevel.doubleBevel)

            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val toastBorder = resolveNearbyChatToastBorder(
                pack = pack,
                look = look,
                borderAlpha = 0.55f,
            )
            assertEquals(
                "${pack.key} nearby chat toast must retain transparent 0.5dp border so no extra stroke competes with the bevel",
                look.borderStroke(Color.Transparent, width = 0.5.dp),
                toastBorder,
            )
        }
    }

    @Test
    fun macAquaChatBarUsesPorcelainSurfaceAndPreservesFocusBorders() {
        val aquaPack = LayoutPacks.MAC_AQUA
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }

        for (palette in listOf(lightPalette, darkPalette)) {
            val colorScheme = buildLinkpointColorScheme(palette, aquaPack)
            val aquaLook = LookResolver.resolve(
                aquaPack,
                colorScheme,
                buildLinkpointExtraColors(palette, aquaPack),
            )

            for (glassEnabled in listOf(true, false)) {
                for (inputFocused in listOf(false, true)) {
                    val config = resolveWorldChatBarSurfaceConfig(
                        navChrome = NavChrome.MAC_AQUA,
                        look = aquaLook,
                        inputFocused = inputFocused,
                        glassEnabled = glassEnabled,
                    )
                    val expectedBorder = aquaLook.borderStroke(
                        color = if (inputFocused) aquaLook.inputFocusedBorder else aquaLook.inputUnfocusedBorder,
                    )
                    assertEquals(aquaLook.inputShape, config.shape)
                    assertEquals(aquaLook.panelSurface, config.containerColor)
                    assertEquals(expectedBorder, config.border)
                    assertTrue(config.applySurfaceTreatment)

                    val (style, policy) = resolveThemedSurfacePolicy(
                        look = aquaLook,
                        colorScheme = colorScheme,
                        glassEnabled = glassEnabled,
                        role = ThemedSurfaceRole.PANEL,
                        shape = config.shape,
                        containerColor = config.containerColor,
                        border = config.border,
                        useDefaultBorder = false,
                        shadowElevation = null,
                        allowSurfaceTreatment = config.applySurfaceTreatment,
                    )
                    assertFalse(policy.useShaderBackdrop)
                    assertEquals(
                        if (glassEnabled) {
                            aquaLook.panelSurface
                        } else {
                            aquaLook.panelSurface.copy(alpha = 1f)
                        },
                        policy.surfaceColor,
                    )
                    assertEquals(expectedBorder, policy.surfaceBorder)
                    assertTrue(policy.shadowElevation > 0.dp)
                    assertEquals(style.shadowElevation, policy.shadowElevation)
                }
            }
        }
    }

    @Test
    fun stargateCommandChatBarAndToastBordersAreSuppressedAcrossFocusAndGlassStates() {
        val stargatePack = LayoutPacks.STARGATE
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }

        for (palette in listOf(lightPalette, darkPalette)) {
            val colorScheme = buildLinkpointColorScheme(palette, stargatePack)
            val stargateLook = LookResolver.resolve(
                stargatePack,
                colorScheme,
                buildLinkpointExtraColors(palette, stargatePack),
            )

            for (glassEnabled in listOf(true, false)) {
                for (inputFocused in listOf(false, true)) {
                    val config = resolveWorldChatBarSurfaceConfig(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        look = stargateLook,
                        inputFocused = inputFocused,
                        glassEnabled = glassEnabled,
                    )
                    assertEquals(stargateLook.inputShape, config.shape)
                    assertEquals(stargateLook.panelSurface, config.containerColor)
                    assertNull(
                        "STARGATE_COMMAND WorldChatBar must suppress ThemedSurface border (focused=$inputFocused, glass=$glassEnabled)",
                        config.border,
                    )

                    val policy = resolveThemedSurfaceBackdropPolicy(
                        surfaceTreatment = stargateLook.surfaceTreatment,
                        colorScheme = colorScheme,
                        glassEnabled = glassEnabled,
                        resolvedContainerColor = config.containerColor,
                        defaultBorder = stargateLook.panelBorder,
                        callerBorder = config.border,
                        useDefaultBorder = false,
                    )
                    assertNull(
                        "STARGATE_COMMAND WorldChatBar must not fall back to default panel border",
                        policy.surfaceBorder,
                    )
                }
            }

            assertNull(
                "STARGATE_COMMAND nearby chat toast must suppress ThemedSurface border",
                resolveNearbyChatToastBorder(
                    pack = LayoutPacks.STARGATE,
                    look = stargateLook,
                    borderAlpha = 0.55f,
                ),
            )
            for (borderedPack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.SKEUOMORPH)) {
                val borderedScheme = buildLinkpointColorScheme(palette, borderedPack)
                val borderedLook = LookResolver.resolve(
                    borderedPack,
                    borderedScheme,
                    buildLinkpointExtraColors(palette, borderedPack),
                )
                assertNotNull(
                    "${borderedPack.key} nearby chat toast must retain its border",
                    resolveNearbyChatToastBorder(
                        pack = borderedPack,
                        look = borderedLook,
                        borderAlpha = 0.55f,
                    ),
                )
            }
            // DEFAULT is now M3 Expressive, with an intentional borderless tonal treatment.
            val defaultPack = LayoutPacks.DEFAULT
            val defaultScheme = buildLinkpointColorScheme(palette, defaultPack)
            val defaultLook = LookResolver.resolve(
                defaultPack,
                defaultScheme,
                buildLinkpointExtraColors(palette, defaultPack),
            )
            assertEquals(NavChrome.M3_EXPRESSIVE, defaultPack.navChrome)
            assertNull(
                "M3 Expressive nearby chat toast must remain borderless",
                resolveNearbyChatToastBorder(
                    pack = defaultPack,
                    look = defaultLook,
                    borderAlpha = 0.55f,
                ),
            )
        }
    }

    @Test
    fun cyberpunkChatBarResolvesContrastVerifiedCornerTickColorsAcrossFocusStates() {
        val pack = LayoutPacks.CYBERPUNK
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }

        for (palette in listOf(lightPalette, darkPalette)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val look = LookResolver.resolve(
                pack,
                cs,
                buildLinkpointExtraColors(palette, pack),
            )
            val focusedSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = NavChrome.CYBERPUNK,
                look = look,
                inputFocused = true,
                glassEnabled = false,
            )
            val unfocusedSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = NavChrome.CYBERPUNK,
                look = look,
                inputFocused = false,
                glassEnabled = false,
            )
            assertEquals(look.inputShape, focusedSurface.shape)
            assertEquals(look.panelSurface, focusedSurface.containerColor)
            assertEquals(look.borderStroke(color = look.inputFocusedBorder), focusedSurface.border)
            assertEquals(look.borderStroke(color = look.inputUnfocusedBorder), unfocusedSurface.border)

            val focusedTick = resolveWorldChatBarCyberpunkTickColor(
                colorScheme = cs,
                surfaceBackground = focusedSurface.containerColor,
                inputFocused = true,
            )
            val unfocusedTick = resolveWorldChatBarCyberpunkTickColor(
                colorScheme = cs,
                surfaceBackground = unfocusedSurface.containerColor,
                inputFocused = false,
            )
            val pillTick = resolveWorldChatBarCyberpunkTickColor(
                colorScheme = cs,
                surfaceBackground = look.panelSurface,
                inputFocused = false,
            )

            assertEquals(1f, focusedTick.alpha, 0.001f)
            assertEquals(1f, unfocusedTick.alpha, 0.001f)
            assertEquals(1f, pillTick.alpha, 0.001f)
            assertTrue(
                "${palette.key} focused Cyberpunk tick contrast < 3.0:1",
                ColorContrast.contrastRatio(focusedTick, focusedSurface.containerColor.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "${palette.key} unfocused Cyberpunk tick contrast < 3.0:1",
                ColorContrast.contrastRatio(unfocusedTick, unfocusedSurface.containerColor.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "${palette.key} pill Cyberpunk tick contrast < 3.0:1",
                ColorContrast.contrastRatio(pillTick, look.panelSurface.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun frostedChatBarUsesPillShapeDisablesInnerTreatmentAndForwardsFocusBorderAndGlassForeground() {
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }
        val frostedPacks = listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.ORBITAL)

        for (palette in listOf(lightPalette, darkPalette)) {
            for (pack in frostedPacks) {
                val colorScheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, colorScheme, extra)

                val unfocusedGlass = resolveWorldChatBarSurfaceConfig(
                    navChrome = pack.navChrome,
                    look = look,
                    inputFocused = false,
                    glassEnabled = true,
                )
                assertEquals(CircleShape, unfocusedGlass.shape)
                assertEquals(Color.Transparent, unfocusedGlass.containerColor)
                assertNull(unfocusedGlass.border)
                assertFalse(unfocusedGlass.applySurfaceTreatment)
                assertEquals(look.liquidGlassForeground, unfocusedGlass.contentColor)
                assertNull(unfocusedGlass.liquidGlassBorderColor)

                val focusedGlass = resolveWorldChatBarSurfaceConfig(
                    navChrome = pack.navChrome,
                    look = look,
                    inputFocused = true,
                    glassEnabled = true,
                )
                assertEquals(CircleShape, focusedGlass.shape)
                assertEquals(Color.Transparent, focusedGlass.containerColor)
                assertNull(focusedGlass.border)
                assertFalse(focusedGlass.applySurfaceTreatment)
                assertEquals(look.liquidGlassForeground, focusedGlass.contentColor)
                assertEquals(look.inputFocusedBorder, focusedGlass.liquidGlassBorderColor)

                val opaqueSurface = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
                val tint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = colorScheme.surfaceContainerHigh,
                    alpha = 0.80f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.9f,
                )
                val drawCache = LiquidGlassDrawCache()
                val resolvedFocusedRim = drawCache.resolvedLiquidGlassBorderColor(
                    explicitBorderColor = focusedGlass.liquidGlassBorderColor,
                    outlineVariant = colorScheme.outlineVariant,
                    opaqueSurfaceColor = opaqueSurface,
                    tint = tint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.9f,
                )
                assertEquals(look.inputFocusedBorder, resolvedFocusedRim)
                assertTrue(
                    "Focused frosted rim must meet WCAG AA chrome contrast against opaque surface (${palette.key}/${pack.key})",
                    ColorContrast.contrastRatio(resolvedFocusedRim, opaqueSurface) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Focused frosted foreground must meet WCAG AA text contrast against opaque surface (${palette.key}/${pack.key})",
                    ColorContrast.contrastRatio(look.liquidGlassForeground, opaqueSurface) >= ColorContrast.WCAG_AA_TEXT,
                )

                val unfocusedNoGlass = resolveWorldChatBarSurfaceConfig(
                    navChrome = pack.navChrome,
                    look = look,
                    inputFocused = false,
                    glassEnabled = false,
                )
                assertEquals(look.inputShape, unfocusedNoGlass.shape)
                assertNotEquals(Color.Transparent, unfocusedNoGlass.containerColor)
                assertEquals(look.panelSurface.copy(alpha = 1f), unfocusedNoGlass.containerColor)
                assertEquals(1f, unfocusedNoGlass.containerColor.alpha, 0.0001f)
                assertEquals(look.borderStroke(color = look.inputUnfocusedBorder), unfocusedNoGlass.border)
                assertTrue(unfocusedNoGlass.applySurfaceTreatment)
                assertNull(unfocusedNoGlass.contentColor)
                assertNull(unfocusedNoGlass.liquidGlassBorderColor)

                val focusedNoGlass = resolveWorldChatBarSurfaceConfig(
                    navChrome = pack.navChrome,
                    look = look,
                    inputFocused = true,
                    glassEnabled = false,
                )
                assertEquals(look.inputShape, focusedNoGlass.shape)
                assertNotEquals(Color.Transparent, focusedNoGlass.containerColor)
                assertEquals(look.panelSurface.copy(alpha = 1f), focusedNoGlass.containerColor)
                assertEquals(1f, focusedNoGlass.containerColor.alpha, 0.0001f)
                assertEquals(look.borderStroke(color = look.inputFocusedBorder), focusedNoGlass.border)
                assertTrue(focusedNoGlass.applySurfaceTreatment)
                assertNull(focusedNoGlass.contentColor)
                assertNull(focusedNoGlass.liquidGlassBorderColor)
            }
        }
    }

    @Test
    fun frostedChatBarFallsBackToOpaqueHighContrastSurfaceAndBordersAcrossAllFrostedChromes() {
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )

        for (palette in listOf(lightPalette, darkPalette)) {
            for (pack in frostedPacks) {
                val colorScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = true)
                val standardLook = LookResolver.resolve(pack, colorScheme, extra, highContrast = false)
                val highContrastLook = LookResolver.resolve(pack, colorScheme, extra, highContrast = true)

                for (inputFocused in listOf(false, true)) {
                    // Explicit highContrast = true parameter gates frosted styling even if look.highContrast is false.
                    val explicitHcConfig = resolveWorldChatBarSurfaceConfig(
                        navChrome = pack.navChrome,
                        look = standardLook,
                        inputFocused = inputFocused,
                        glassEnabled = true,
                        colorScheme = colorScheme,
                        extra = extra,
                        highContrast = true,
                    )
                    val expectedExplicitBorder = standardLook.borderStroke(
                        color = if (inputFocused) standardLook.inputFocusedBorder else standardLook.inputUnfocusedBorder,
                    )
                    assertEquals(standardLook.inputShape, explicitHcConfig.shape)
                    assertEquals(standardLook.panelSurface.copy(alpha = 1f), explicitHcConfig.containerColor)
                    assertEquals(1f, explicitHcConfig.containerColor.alpha, 0.0001f)
                    assertEquals(expectedExplicitBorder, explicitHcConfig.border)
                    assertTrue(explicitHcConfig.applySurfaceTreatment)
                    assertNull(explicitHcConfig.contentColor)
                    assertNull(explicitHcConfig.liquidGlassBorderColor)

                    // look.highContrast = true also gates frosted styling even when highContrast parameter defaults to false.
                    val lookHcConfig = resolveWorldChatBarSurfaceConfig(
                        navChrome = pack.navChrome,
                        look = highContrastLook,
                        inputFocused = inputFocused,
                        glassEnabled = true,
                        colorScheme = colorScheme,
                        extra = extra,
                    )
                    val expectedLookBorder = highContrastLook.borderStroke(
                        color = if (inputFocused) highContrastLook.inputFocusedBorder else highContrastLook.inputUnfocusedBorder,
                    )
                    assertEquals(highContrastLook.inputShape, lookHcConfig.shape)
                    assertEquals(highContrastLook.panelSurface.copy(alpha = 1f), lookHcConfig.containerColor)
                    assertEquals(1f, lookHcConfig.containerColor.alpha, 0.0001f)
                    assertEquals(expectedLookBorder, lookHcConfig.border)
                    assertTrue(lookHcConfig.applySurfaceTreatment)
                    assertNull(lookHcConfig.contentColor)
                    assertNull(lookHcConfig.liquidGlassBorderColor)
                }
            }
        }
    }

    @Test
    fun frutigerAeroChatBarPreservesOuterBorderInHighContrastMode() {
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }
        val aeroPack = LayoutPacks.FRUTIGER_AERO

        for (palette in listOf(lightPalette, darkPalette)) {
            val standardScheme = buildLinkpointColorScheme(palette, aeroPack, highContrast = false)
            val standardExtra = buildLinkpointExtraColors(palette, aeroPack, highContrast = false)
            val standardLook = LookResolver.resolve(aeroPack, standardScheme, standardExtra, highContrast = false)

            val hcScheme = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, highContrast = true)
            val highContrastLook = LookResolver.resolve(aeroPack, hcScheme, hcExtra, highContrast = true)

            assertEquals(SurfaceTreatment.GLOSS, standardLook.surfaceTreatment)
            assertEquals(SurfaceTreatment.STANDARD, highContrastLook.surfaceTreatment)

            // Standard mode keeps the borderless gloss rim when unfocused with glass enabled.
            val standardUnfocused = resolveWorldChatBarSurfaceConfig(
                navChrome = aeroPack.navChrome,
                look = standardLook,
                inputFocused = false,
                glassEnabled = true,
                colorScheme = standardScheme,
                extra = standardExtra,
                highContrast = false,
            )
            assertNull(standardUnfocused.border)

            // Explicit highContrast = true preserves the outer border even when look.highContrast is false.
            val explicitHcUnfocused = resolveWorldChatBarSurfaceConfig(
                navChrome = aeroPack.navChrome,
                look = standardLook,
                inputFocused = false,
                glassEnabled = true,
                colorScheme = hcScheme,
                extra = hcExtra,
                highContrast = true,
            )
            val expectedExplicitBorder = standardLook.borderStroke(color = standardLook.inputUnfocusedBorder)
            assertEquals(standardLook.panelShape, explicitHcUnfocused.shape)
            assertTrue(explicitHcUnfocused.applySurfaceTreatment)
            assertEquals(expectedExplicitBorder, explicitHcUnfocused.border)
            val explicitHcPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = LookResolver.effectiveSurfaceTreatment(aeroPack, highContrast = true),
                colorScheme = hcScheme,
                glassEnabled = true,
                resolvedContainerColor = explicitHcUnfocused.containerColor,
                defaultBorder = standardLook.panelBorder,
                callerBorder = explicitHcUnfocused.border,
                useDefaultBorder = false,
                highContrast = true,
            )
            assertFalse(explicitHcPolicy.useShaderBackdrop)
            assertEquals(expectedExplicitBorder, explicitHcPolicy.surfaceBorder)

            // look.highContrast = true preserves the outer border even when highContrast parameter defaults to false.
            val lookHcUnfocused = resolveWorldChatBarSurfaceConfig(
                navChrome = aeroPack.navChrome,
                look = highContrastLook,
                inputFocused = false,
                glassEnabled = true,
                colorScheme = hcScheme,
                extra = hcExtra,
            )
            val expectedLookBorder = highContrastLook.borderStroke(color = highContrastLook.inputUnfocusedBorder)
            assertEquals(highContrastLook.panelShape, lookHcUnfocused.shape)
            assertTrue(lookHcUnfocused.applySurfaceTreatment)
            assertEquals(expectedLookBorder, lookHcUnfocused.border)
            val lookHcPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = highContrastLook.surfaceTreatment,
                colorScheme = hcScheme,
                glassEnabled = true,
                resolvedContainerColor = lookHcUnfocused.containerColor,
                defaultBorder = highContrastLook.panelBorder,
                callerBorder = lookHcUnfocused.border,
                useDefaultBorder = false,
                highContrast = true,
            )
            assertFalse(lookHcPolicy.useShaderBackdrop)
            assertEquals(expectedLookBorder, lookHcPolicy.surfaceBorder)
        }
    }

    @Test
    fun pspXmbNearbyChatToastsFallBackToOpaqueHighContrastSurfaceAndMeet7To1AcrossAll64Palettes() {
        val pack = LayoutPacks.PSP_XMB
        val chrome = LookResolver.worldChatChromeFor(pack.navChrome)
        val backdrops = listOf(Color.Black, Color.White)

        for (palette in Palettes.ALL) {
            val standardScheme = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val standardExtra = buildLinkpointExtraColors(palette, pack, highContrast = false)
            val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack, highContrast = true)
            val standardLook = LookResolver.resolve(pack, standardScheme, standardExtra, highContrast = false)
            val highContrastLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)

            for (glassEnabled in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    val expectedApplySurfaceTreatment = !glassEnabled || highContrast
                    assertEquals(
                        "${palette.key} glassEnabled=$glassEnabled highContrast=$highContrast applySurfaceTreatment",
                        expectedApplySurfaceTreatment,
                        resolveNearbyChatToastApplySurfaceTreatment(
                            navChrome = pack.navChrome,
                            toastChromeStyle = chrome.toastChromeStyle,
                            glassEnabled = glassEnabled,
                            highContrast = highContrast,
                        ),
                    )

                    // Asymmetric case 1: explicit highContrast = true with a standard ResolvedLook (look.highContrast = false).
                    // Asymmetric case 2: look.highContrast = true with default highContrast = false.
                    if (highContrast) {
                        val explicitColors = resolveNearbyChatToastColors(
                            colorScheme = standardScheme,
                            look = standardLook,
                            extra = standardExtra,
                            glassEnabled = glassEnabled,
                            highContrast = true,
                        )
                        val lookHcColors = resolveNearbyChatToastColors(
                            colorScheme = hcScheme,
                            look = highContrastLook,
                            extra = hcExtra,
                            glassEnabled = glassEnabled,
                        )

                        for (age in 0..2) {
                            val explicitAlpha = resolveNearbyChatToastSurfaceAlpha(
                                pack = pack,
                                look = standardLook,
                                ageFromNewest = age,
                                highContrast = true,
                            )
                            assertEquals(
                                "${palette.key} explicit HC age=$age glass=$glassEnabled alpha",
                                1f,
                                explicitAlpha,
                                0.0001f,
                            )
                            val explicitSurface = standardLook.panelSurface.copy(alpha = explicitAlpha)
                            assertEquals(standardLook.panelSurface.copy(alpha = 1f), explicitSurface)

                            val lookHcAlpha = resolveNearbyChatToastSurfaceAlpha(
                                pack = pack,
                                look = highContrastLook,
                                ageFromNewest = age,
                            )
                            assertEquals(
                                "${palette.key} look HC age=$age glass=$glassEnabled alpha",
                                1f,
                                lookHcAlpha,
                                0.0001f,
                            )
                            val lookHcSurface = highContrastLook.panelSurface.copy(alpha = lookHcAlpha)
                            assertEquals(highContrastLook.panelSurface.copy(alpha = 1f), lookHcSurface)

                            for (backdrop in backdrops) {
                                val explicitComposited = ColorContrast.compositeOver(explicitSurface, backdrop)
                                val explicitBodyRatio = ColorContrast.contrastRatio(explicitColors.body, explicitComposited)
                                val explicitSenderRatio = ColorContrast.contrastRatio(explicitColors.sender, explicitComposited)
                                assertTrue(
                                    "${palette.key} explicit HC glass=$glassEnabled age=$age body contrast $explicitBodyRatio < 7.0",
                                    explicitBodyRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                                )
                                assertTrue(
                                    "${palette.key} explicit HC glass=$glassEnabled age=$age sender contrast $explicitSenderRatio < 7.0",
                                    explicitSenderRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                                )

                                val lookHcComposited = ColorContrast.compositeOver(lookHcSurface, backdrop)
                                val lookHcBodyRatio = ColorContrast.contrastRatio(lookHcColors.body, lookHcComposited)
                                val lookHcSenderRatio = ColorContrast.contrastRatio(lookHcColors.sender, lookHcComposited)
                                assertTrue(
                                    "${palette.key} look HC glass=$glassEnabled age=$age body contrast $lookHcBodyRatio < 7.0",
                                    lookHcBodyRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                                )
                                assertTrue(
                                    "${palette.key} look HC glass=$glassEnabled age=$age sender contrast $lookHcSenderRatio < 7.0",
                                    lookHcSenderRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                                )
                            }
                        }
                    } else {
                        val expectedStandardAlphas = listOf(0.88f, 0.80f, 0.72f)
                        for (age in 0..2) {
                            assertEquals(
                                "${palette.key} standard age=$age glass=$glassEnabled alpha",
                                expectedStandardAlphas[age],
                                resolveNearbyChatToastSurfaceAlpha(
                                    pack = pack,
                                    look = standardLook,
                                    ageFromNewest = age,
                                    highContrast = false,
                                ),
                                0.0001f,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun frostedChatBarContentAndToastColorsMeetWcagContrastAcrossAll64Palettes() {
        val frostedPacks = listOf(LayoutPacks.ORBITAL, LayoutPacks.LIQUID_GLASS)

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, colorScheme, extra)

                val pillTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = colorScheme.surfaceContainerHigh,
                    alpha = 0.80f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.9f,
                )
                val cardHighlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, extra.isLight)
                val cardTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = look.panelSurface,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = cardHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                )
                val pillEnvelope = buildList {
                    add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
                    addAll(
                        ColorContrast.liquidGlassCompositeEnvelope(
                            tint = pillTint,
                            highlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            refractionStrength = 0.9f,
                        ),
                    )
                }
                val toastEnvelope = buildList {
                    add(look.panelSurface.copy(alpha = 1f))
                    addAll(
                        ColorContrast.liquidGlassCompositeEnvelope(
                            tint = cardTint,
                            highlight = cardHighlight,
                            isLight = extra.isLight,
                            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        ),
                    )
                }

                val contentColors = resolveWorldChatBarContentColors(
                    colorScheme = colorScheme,
                    look = look,
                    extra = extra,
                    glassEnabled = true,
                )
                assertEquals(look.liquidGlassForeground, contentColors.inputText)
                assertEquals(look.liquidGlassSecondaryForeground, contentColors.placeholder)
                assertEquals(look.liquidGlassSecondaryForeground, contentColors.inactiveIcon)
                assertEquals(0.45f, contentColors.disabledSendIcon.alpha, 0.001f)
                assertNotEquals(contentColors.activeIcon, contentColors.disabledSendIcon)

                for (bg in pillEnvelope) {
                    assertTrue(
                        "${palette.key}/${pack.key} frosted inputText contrast < 4.5:1",
                        ColorContrast.contrastRatio(contentColors.inputText, bg) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "${palette.key}/${pack.key} frosted placeholder contrast < 4.5:1",
                        ColorContrast.contrastRatio(contentColors.placeholder, bg) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "${palette.key}/${pack.key} frosted cursor contrast < 3.0:1",
                        ColorContrast.contrastRatio(contentColors.cursor, bg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "${palette.key}/${pack.key} frosted activeIcon contrast < 3.0:1",
                        ColorContrast.contrastRatio(contentColors.activeIcon, bg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "${palette.key}/${pack.key} frosted inactiveIcon contrast < 3.0:1",
                        ColorContrast.contrastRatio(contentColors.inactiveIcon, bg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "${palette.key}/${pack.key} frosted listeningIcon contrast < 3.0:1",
                        ColorContrast.contrastRatio(contentColors.listeningIcon, bg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }

                val toastColors = resolveNearbyChatToastColors(
                    colorScheme = colorScheme,
                    look = look,
                    extra = extra,
                    glassEnabled = true,
                )
                assertEquals(look.liquidGlassForeground, toastColors.body)
                for (bg in toastEnvelope) {
                    assertTrue(
                        "${palette.key}/${pack.key} frosted toast body contrast < 4.5:1",
                        ColorContrast.contrastRatio(toastColors.body, bg) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "${palette.key}/${pack.key} frosted toast sender contrast < 4.5:1",
                        ColorContrast.contrastRatio(toastColors.sender, bg) >= ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun nonFrostedAndGlassDisabledPreserveDefaultChatBarAndToastColors() {
        val samplePalettes = listOf(
            Palettes.ALL.first { !it.light },
            Palettes.ALL.first { it.light },
        )
        val nonFrostedNonGlossPacks = LayoutPacks.ALL.filter {
            val treatment = LookResolver.surfaceTreatmentFor(it)
            treatment != SurfaceTreatment.FROSTED && treatment != SurfaceTreatment.GLOSS
        }
        assertTrue("Expected non-frosted, non-gloss layout packs", nonFrostedNonGlossPacks.isNotEmpty())

        for (palette in samplePalettes) {
            for (pack in listOf(LayoutPacks.ORBITAL, LayoutPacks.LIQUID_GLASS)) {
                val colorScheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, colorScheme, extra)

                val contentColors = resolveWorldChatBarContentColors(
                    colorScheme = colorScheme,
                    look = look,
                    extra = extra,
                    glassEnabled = false,
                )
                assertEquals(colorScheme.onSurface, contentColors.inputText)
                assertEquals(extra.mutedOnSurface, contentColors.placeholder)
                assertEquals(colorScheme.primary, contentColors.cursor)
                assertEquals(colorScheme.primary, contentColors.activeIcon)
                assertEquals(colorScheme.onSurfaceVariant, contentColors.inactiveIcon)
                assertEquals(colorScheme.error, contentColors.listeningIcon)
                assertEquals(colorScheme.onSurfaceVariant.copy(alpha = 0.45f), contentColors.disabledSendIcon)

                val toastColors = resolveNearbyChatToastColors(
                    colorScheme = colorScheme,
                    look = look,
                    extra = extra,
                    glassEnabled = false,
                )
                assertEquals(colorScheme.onSurface, toastColors.body)
                assertEquals(colorScheme.secondary, toastColors.sender)
            }

            for (pack in nonFrostedNonGlossPacks) {
                val colorScheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, colorScheme, extra)

                val contentColors = resolveWorldChatBarContentColors(
                    colorScheme = colorScheme,
                    look = look,
                    extra = extra,
                    glassEnabled = true,
                )
                assertEquals(colorScheme.onSurface, contentColors.inputText)
                assertEquals(extra.mutedOnSurface, contentColors.placeholder)
                assertEquals(colorScheme.primary, contentColors.cursor)
                assertEquals(colorScheme.primary, contentColors.activeIcon)
                assertEquals(colorScheme.onSurfaceVariant, contentColors.inactiveIcon)
                assertEquals(colorScheme.error, contentColors.listeningIcon)
                assertEquals(colorScheme.onSurfaceVariant.copy(alpha = 0.45f), contentColors.disabledSendIcon)

                if (look.surfaceTreatment != SurfaceTreatment.AQUA_PORCELAIN) {
                    val toastColors = resolveNearbyChatToastColors(
                        colorScheme = colorScheme,
                        look = look,
                        extra = extra,
                        glassEnabled = true,
                    )
                    assertEquals(colorScheme.onSurface, toastColors.body)
                    assertEquals(colorScheme.secondary, toastColors.sender)
                }
            }
        }
    }

    @Test
    fun glossChatBarAndToastColorsMeetWcagAaAcrossAll64PalettesRegardlessOfGlassEnabled() {
        val glossPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.GLOSS
        }
        assertTrue("Expected at least one GLOSS layout pack", glossPacks.isNotEmpty())

        for (pack in glossPacks) {
            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, colorScheme, extra)
                val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
                val opaqueHighlight = glossHighlight.copy(alpha = 1f)
                val pillBase = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
                val panelBase = look.panelSurface.copy(alpha = 1f)
                val glossEnvelope = listOf(
                    pillBase,
                    panelBase,
                    ColorContrast.aeroGlossCompositedSurface(pillBase, glossHighlight),
                    ColorContrast.aeroGlossCompositedSurface(panelBase, glossHighlight),
                )
                val toastGlossEnvelope = resolveNearbyChatToastGlossEnvelope(
                    colorScheme = colorScheme,
                    look = look,
                    extra = extra,
                )
                assertTrue(
                    "Expected non-empty translucent gloss toast envelope for ${palette.key}/${pack.key}",
                    toastGlossEnvelope.isNotEmpty(),
                )
                val expectedToastAlphas = listOf(0.88f, 0.80f, 0.72f)
                val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(panelBase))
                val agslGlossedOpaque = ColorContrast.aeroGlossCompositedSurface(panelBase, opaqueHighlight)

                for (glassEnabled in listOf(true, false)) {
                    val contentColors = resolveWorldChatBarContentColors(
                        colorScheme = colorScheme,
                        look = look,
                        extra = extra,
                        glassEnabled = glassEnabled,
                    )
                    val toastColors = resolveNearbyChatToastColors(
                        colorScheme = colorScheme,
                        look = look,
                        extra = extra,
                        glassEnabled = glassEnabled,
                    )

                    assertEquals(
                        "${palette.key}/${pack.key} glassEnabled=$glassEnabled disabledSendIcon alpha",
                        0.45f,
                        contentColors.disabledSendIcon.alpha,
                        0.005f,
                    )
                    assertEquals(
                        "${palette.key}/${pack.key} glassEnabled=$glassEnabled disabledSendIcon base tint",
                        contentColors.inactiveIcon.copy(alpha = 0.45f),
                        contentColors.disabledSendIcon,
                    )

                    for (bg in glossEnvelope) {
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled inputText contrast < 4.5:1",
                            ColorContrast.contrastRatio(contentColors.inputText, bg) >= ColorContrast.WCAG_AA_TEXT,
                        )
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled placeholder contrast < 4.5:1",
                            ColorContrast.contrastRatio(contentColors.placeholder, bg) >= ColorContrast.WCAG_AA_TEXT,
                        )
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled cursor contrast < 3.0:1",
                            ColorContrast.contrastRatio(contentColors.cursor, bg) >= ColorContrast.WCAG_AA_CHROME,
                        )
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled activeIcon contrast < 3.0:1",
                            ColorContrast.contrastRatio(contentColors.activeIcon, bg) >= ColorContrast.WCAG_AA_CHROME,
                        )
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled inactiveIcon contrast < 3.0:1",
                            ColorContrast.contrastRatio(contentColors.inactiveIcon, bg) >= ColorContrast.WCAG_AA_CHROME,
                        )
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled listeningIcon contrast < 3.0:1",
                            ColorContrast.contrastRatio(contentColors.listeningIcon, bg) >= ColorContrast.WCAG_AA_CHROME,
                        )
                    }

                    for (bg in toastGlossEnvelope) {
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled toast body contrast < 4.5:1 against $bg",
                            ColorContrast.contrastRatio(toastColors.body, bg) >= ColorContrast.WCAG_AA_TEXT,
                        )
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled toast sender contrast < 4.5:1 against $bg",
                            ColorContrast.contrastRatio(toastColors.sender, bg) >= ColorContrast.WCAG_AA_TEXT,
                        )
                    }

                    expectedToastAlphas.forEachIndexed { age, requestedAlpha ->
                        val requestedContainer = look.panelSurface.copy(alpha = requestedAlpha)
                        val resolvedContainer = resolveNearbyChatToastGlossContainerColor(
                            containerColor = requestedContainer,
                            colorScheme = colorScheme,
                            extra = extra,
                        )
                        assertTrue(
                            "${palette.key}/${pack.key} age=$age resolved alpha (${resolvedContainer.alpha}) must stay in [${requestedContainer.alpha}, 1f]",
                            resolvedContainer.alpha in requestedContainer.alpha - 0.0001f..1f + 0.0001f,
                        )
                        if (palette.key in setOf("aero", "aero_aurora", "aurora")) {
                            assertEquals(
                                "${palette.key}/${pack.key} age=$age must preserve exact Aero toast alpha",
                                requestedContainer.alpha,
                                resolvedContainer.alpha,
                                0.0001f,
                            )
                        }
                        val effectiveAlpha = if (glassEnabled) resolvedContainer.alpha else 1f
                        val backdrops = listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)
                        for ((backdropName, backdrop) in backdrops) {
                            val unglossedSurface = if (effectiveAlpha < 1f) {
                                ColorContrast.compositeOver(panelBase.copy(alpha = effectiveAlpha), backdrop)
                            } else {
                                panelBase
                            }
                            val agslSurface = if (effectiveAlpha < 1f) {
                                ColorContrast.compositeOver(agslGlossedOpaque.copy(alpha = effectiveAlpha), backdrop)
                            } else {
                                agslGlossedOpaque
                            }
                            val canvasSurface = ColorContrast.compositeOver(
                                opaqueHighlight.copy(alpha = upperPeak),
                                unglossedSurface,
                            )
                            for ((pathName, surface) in listOf(
                                "unglossed" to unglossedSurface,
                                "agsl" to agslSurface,
                                "canvas" to canvasSurface,
                            )) {
                                val bodyRatio = ColorContrast.contrastRatio(toastColors.body, surface)
                                assertTrue(
                                    "${palette.key}/${pack.key} glass=$glassEnabled age=$age $backdropName/$pathName body (${"%.2f".format(bodyRatio)}:1) < 4.5:1",
                                    bodyRatio >= ColorContrast.WCAG_AA_TEXT,
                                )
                                val senderRatio = ColorContrast.contrastRatio(toastColors.sender, surface)
                                assertTrue(
                                    "${palette.key}/${pack.key} glass=$glassEnabled age=$age $backdropName/$pathName sender (${"%.2f".format(senderRatio)}:1) < 4.5:1",
                                    senderRatio >= ColorContrast.WCAG_AA_TEXT,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun macAquaToastColorsMeetWcagAaAcrossAll64PalettesRegardlessOfGlassEnabled() {
        val aquaPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.AQUA_PORCELAIN
        }
        assertTrue("Expected at least one AQUA_PORCELAIN layout pack", aquaPacks.isNotEmpty())

        for (pack in aquaPacks) {
            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, colorScheme, extra)
                for (glassEnabled in listOf(true, false)) {
                    val aquaPolicy = MacAquaAccessibilityPolicy.from(
                        highContrast = look.highContrast,
                        glassEnabled = glassEnabled,
                        textFloor = look.textFloor,
                        chromeFloor = look.chromeFloor,
                    )
                    val aquaEnvelope = resolveNearbyChatToastAquaGelEnvelope(
                        colorScheme = colorScheme,
                        look = look,
                        extra = extra,
                        policy = aquaPolicy,
                    )
                    assertTrue("Expected non-empty Aqua gel toast envelope for ${palette.key}/${pack.key}", aquaEnvelope.isNotEmpty())
                    val toastColors = resolveNearbyChatToastColors(
                        colorScheme = colorScheme,
                        look = look,
                        extra = extra,
                        glassEnabled = glassEnabled,
                    )
                    for (bg in aquaEnvelope) {
                        val bodyRatio = ColorContrast.contrastRatio(toastColors.body, bg)
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled Aqua toast body contrast ($bodyRatio) < 4.5:1 against $bg",
                            bodyRatio >= ColorContrast.WCAG_AA_TEXT,
                        )
                        val senderRatio = ColorContrast.contrastRatio(toastColors.sender, bg)
                        assertTrue(
                            "${palette.key}/${pack.key} glassEnabled=$glassEnabled Aqua toast sender contrast ($senderRatio) < 4.5:1 against $bg",
                            senderRatio >= ColorContrast.WCAG_AA_TEXT,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun macAquaDarkGlassToastContrastCoversActualShaderStopsOverBrightViewport() {
        val palette = Palettes.ALL.single { it.key == "liquid_glass_dark" }
        val pack = LayoutPacks.MAC_AQUA
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, scheme)
        val look = LookResolver.resolve(pack, scheme, extra)
        val textColors = resolveNearbyChatToastColors(scheme, look, extra, glassEnabled = true)

        fun composite(foreground: Color, background: Color): Color = Color(
            red = foreground.red * foreground.alpha + background.red * (1f - foreground.alpha),
            green = foreground.green * foreground.alpha + background.green * (1f - foreground.alpha),
            blue = foreground.blue * foreground.alpha + background.blue * (1f - foreground.alpha),
            alpha = 1f,
        )

        val policy = app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy.from(
            highContrast = false,
            glassEnabled = true,
        )
        for (alpha in listOf(0.88f, 0.80f, 0.72f)) {
            val gel = resolveNearbyChatToastAquaGelStyle(look.panelSurface.copy(alpha = alpha), scheme, extra, policy)
            val stops = macAquaGelColorStops(gel.base, gel.highlight, glassEnabled = true)
            for (viewport in listOf(Color.Black, Color.White)) {
                for ((_, body) in stops.bodyStops) {
                    val base = composite(body, viewport)
                    for (overlay in stops.specularStops + stops.bottomBounceStops) {
                        val background = composite(overlay, base)
                        for (foreground in listOf(textColors.body, textColors.sender)) {
                            val ratio = ColorContrast.contrastRatio(foreground, background)
                            assertTrue("Actual gel stop contrast $ratio < 4.5:1 (alpha=$alpha)", ratio >= 4.5)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun nestedChatBarBadgesDisableSurfaceTreatmentAndPreserveOpaqueContrastAcrossAll64Palettes() {
        assertFalse(
            "Nested chat bar badges must disable surface treatment",
            WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
        )
        val frostedPacks = listOf(LayoutPacks.ORBITAL, LayoutPacks.LIQUID_GLASS)

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, colorScheme, extra)

                val badgePairs = listOf(
                    "channel" to (resolveWorldChatChannelBadgeContainerColor(colorScheme) to colorScheme.onSurfaceVariant),
                    "say_unread" to (colorScheme.primaryContainer to colorScheme.onPrimaryContainer),
                    "shout" to (colorScheme.tertiaryContainer to colorScheme.onTertiaryContainer),
                    "whisper" to (colorScheme.secondaryContainer to colorScheme.onSecondaryContainer),
                )

                for ((name, colors) in badgePairs) {
                    val (badgeBg, badgeFg) = colors
                    val (_, policy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = colorScheme,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = badgeBg,
                        contentColor = badgeFg,
                        allowSurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                    )
                    assertFalse(
                        "${palette.key}/${pack.key} $name badge must not use nested frosted shader backdrop",
                        policy.useShaderBackdrop,
                    )
                    assertEquals(
                        "${palette.key}/${pack.key} $name badge must preserve opaque fill",
                        badgeBg,
                        policy.surfaceColor,
                    )
                    assertTrue(
                        "${palette.key}/${pack.key} $name badge contrast < 4.5:1",
                        ColorContrast.contrastRatio(badgeFg, policy.surfaceColor) >= ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun artDecoChatBarAndNearbyToastSuppressSurfaceBorderAcrossFocusAndGlassStates() {
        val palettes = listOf(
            Palettes.byKey("deco"),
            Palettes.byKey("ink"),
            Palettes.ALL.first { it.light },
        )
        for (palette in palettes) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val look = LookResolver.resolve(
                LayoutPacks.RULE_RAIL,
                cs,
                buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL),
            )
            for (inputFocused in listOf(false, true)) {
                for (glassEnabled in listOf(false, true)) {
                    val config = resolveWorldChatBarSurfaceConfig(
                        navChrome = NavChrome.LEFT_RAIL,
                        look = look,
                        inputFocused = inputFocused,
                        glassEnabled = glassEnabled,
                    )
                    assertNull(
                        "LEFT_RAIL WorldChatBar must suppress ThemedSurface border (${palette.key}, focused=$inputFocused, glass=$glassEnabled)",
                        config.border,
                    )
                    val policy = resolveThemedSurfaceBackdropPolicy(
                        surfaceTreatment = look.surfaceTreatment,
                        colorScheme = cs,
                        glassEnabled = glassEnabled,
                        resolvedContainerColor = config.containerColor,
                        defaultBorder = look.panelBorder,
                        callerBorder = config.border,
                        useDefaultBorder = false,
                    )
                    assertNull(
                        "LEFT_RAIL WorldChatBar must not fall back to default panel border (${palette.key})",
                        policy.surfaceBorder,
                    )
                }
            }
            for (borderAlpha in listOf(0.55f, 0.45f, 0.35f)) {
                assertNull(
                    "LEFT_RAIL nearby chat toast must suppress ThemedSurface border (${palette.key}, alpha=$borderAlpha)",
                    resolveNearbyChatToastBorder(
                        pack = LayoutPacks.RULE_RAIL,
                        look = look,
                        borderAlpha = borderAlpha,
                    ),
                )
            }
        }
    }

    private class CountingChatList(private val delegate: List<ChatEntry>) : AbstractList<ChatEntry>() {
        var reads: Long = 0L
            private set

        override val size: Int
            get() = delegate.size

        override fun get(index: Int): ChatEntry {
            reads++
            return delegate[index]
        }
    }

    @Test
    fun collectRecentLocalLinesPreservesChronologicalOrderFiltersImAndMutedAndBoundsTailReads() {
        val mutedSender = UUID.randomUUID()
        val normalSender = UUID.randomUUID()
        val entries = (1L..1_000L).map { id ->
            val kind = when {
                id % 5L == 0L -> ChatKind.IM
                id % 7L == 0L -> ChatKind.OBJECT_IM
                id % 11L == 0L -> ChatKind.SYSTEM
                else -> ChatKind.LOCAL
            }
            val sender = if (id % 6L == 0L) mutedSender else normalSender
            testChatEntry(
                id = id,
                kind = kind,
                fromId = if (kind == ChatKind.SYSTEM) null else sender,
                fromName = if (kind == ChatKind.SYSTEM) "System" else "Sender $id",
                text = "Line $id",
            )
        }
        val mutedIds = setOf(mutedSender)
        val expected = entries
            .filter { it.kind == ChatKind.LOCAL || it.kind == ChatKind.OBJECT_IM || it.kind == ChatKind.SYSTEM }
            .filter { it.fromId == null || it.fromId !in mutedIds }
            .takeLast(WORLD_CHAT_MINI_FEED_LIMIT)

        val counting = CountingChatList(entries)
        val actual = collectRecentLocalLines(counting, mutedIds)

        assertEquals(expected, actual)
        assertEquals(WORLD_CHAT_MINI_FEED_LIMIT, actual.size)
        assertTrue(
            "Expected bounded tail scan (<= 40 reads on 1,000 entries), got ${counting.reads}",
            counting.reads <= 40L,
        )
        assertTrue(collectRecentLocalLines(emptyList(), mutedIds).isEmpty())
        assertTrue(collectRecentLocalLines(entries, mutedIds, limit = 0).isEmpty())
    }

    @Test
    fun nearbyChatToastQueueHandlesLargeBurstsRingBufferEvictionAndTailOnlyReads() {
        val mutedSender = UUID.randomUUID()
        val normalSender = UUID.randomUUID()
        val queue = NearbyChatToastQueue()

        val initial = (1L..1_000L).map { id ->
            testChatEntry(id = id, kind = ChatKind.LOCAL, fromId = normalSender, text = "History $id")
        }
        assertTrue(queue.ingest(initial, mutedIds = setOf(mutedSender), nowMs = 1_000L).isEmpty())

        // Burst of 20 mixed entries (> 12 mini-feed limit) still reaches toast queue via allChat.
        val burstEntries = (1_001L..1_020L).map { id ->
            val kind = if (id % 4L == 0L) ChatKind.IM else ChatKind.LOCAL
            val from = if (id == 1_019L) mutedSender else normalSender
            testChatEntry(id = id, kind = kind, fromId = from, text = "Burst $id")
        }
        val withBurst = CountingChatList(initial + burstEntries)
        val afterBurst = queue.ingest(withBurst, mutedIds = setOf(mutedSender), nowMs = 2_000L)
        assertEquals(listOf(1_015L, 1_017L, 1_018L), afterBurst.map { it.entry.id })
        assertTrue(
            "Expected tail-only scan for 20-entry burst (<= 60 reads), got ${withBurst.reads}",
            withBurst.reads <= 60L,
        )

        // Ring-buffer eviction drops oldest 50 head entries and appends 1 new local entry.
        val evictedWindow = (initial + burstEntries).drop(50) +
            testChatEntry(id = 1_021L, kind = ChatKind.LOCAL, fromId = normalSender, text = "After eviction")
        val countingEvicted = CountingChatList(evictedWindow)
        val afterEviction = queue.ingest(countingEvicted, mutedIds = setOf(mutedSender), nowMs = 3_000L)
        assertEquals(listOf(1_017L, 1_018L, 1_021L), afterEviction.map { it.entry.id })
        assertTrue(
            "Expected O(1) tail scan after ring-buffer eviction (<= 5 reads), got ${countingEvicted.reads}",
            countingEvicted.reads <= 5L,
        )
    }

    @Test
    fun worldChatBarTailFirstMicrobenchmarkComparesBaselineFullScanAt1000Entries() {
        val mutedSender = UUID.randomUUID()
        val normalSender = UUID.randomUUID()
        val mutedIds = setOf(mutedSender)
        val historySize = 1_000
        val arrivalCount = 500

        fun buildEntry(id: Long): ChatEntry {
            val kind = when {
                id % 5L == 0L -> ChatKind.IM
                id % 9L == 0L -> ChatKind.OBJECT_IM
                id % 13L == 0L -> ChatKind.SYSTEM
                else -> ChatKind.LOCAL
            }
            val fromId = when {
                kind == ChatKind.SYSTEM -> null
                id % 11L == 0L -> mutedSender
                else -> normalSender
            }
            return testChatEntry(
                id = id,
                kind = kind,
                fromId = fromId,
                fromName = if (kind == ChatKind.SYSTEM) "System" else "Resident ${id % 20L}",
                text = "Message $id",
            )
        }

        val initialWindow = ArrayList<ChatEntry>(historySize).apply {
            for (id in 1L..historySize.toLong()) {
                this += buildEntry(id)
            }
        }
        val arrivalSnapshots = ArrayList<List<ChatEntry>>(arrivalCount)
        val rolling = ArrayList(initialWindow)
        for (step in 1..arrivalCount) {
            val _ = rolling.removeAt(0)
            rolling += buildEntry(historySize.toLong() + step.toLong())
            arrivalSnapshots += ArrayList(rolling)
        }

        fun runBaselinePass(countVisits: Boolean): Pair<Long, Long> {
            val toastLastSeen = longArrayOf(initialWindow.maxOf { it.id })
            val toastActive = ArrayList<NearbyChatToastItem>()
            val coalescerLastSeen = longArrayOf(initialWindow.maxOf { it.id })
            var totalVisits = 0L
            var checksum = 0L
            val t0 = System.nanoTime()
            for (step in 0 until arrivalCount) {
                val raw = arrivalSnapshots[step]
                val entries: List<ChatEntry> = if (countVisits) CountingChatList(raw) else raw
                val localLines = ArrayList<ChatEntry>(entries.size)
                for (i in 0 until entries.size) {
                    val e = entries[i]
                    if (isWorldChatLocalKind(e.kind) && (e.fromId == null || e.fromId !in mutedIds)) {
                        localLines += e
                    }
                }
                val recent = if (localLines.size <= WORLD_CHAT_MINI_FEED_LIMIT) {
                    localLines
                } else {
                    localLines.subList(localLines.size - WORLD_CHAT_MINI_FEED_LIMIT, localLines.size)
                }
                val nowMs = 10_000L + step * 100L
                val _ = toastActive.removeAll { it.expiresAtMs <= nowMs }
                for (i in 0 until localLines.size) {
                    val e = localLines[i]
                    if (e.id <= toastLastSeen[0]) continue
                    toastLastSeen[0] = e.id
                    if (!e.outgoing && e.text.isNotBlank()) {
                        toastActive += NearbyChatToastItem(e, nowMs + NearbyChatToastQueue.DEFAULT_TIMEOUT_MS)
                    }
                }
                while (toastActive.size > NearbyChatToastQueue.DEFAULT_MAX_VISIBLE) {
                    val _ = toastActive.removeAt(0)
                }
                for (i in 0 until localLines.size) {
                    val e = localLines[i]
                    if (e.id <= coalescerLastSeen[0]) continue
                    coalescerLastSeen[0] = e.id
                }
                if (countVisits) {
                    totalVisits += (entries as CountingChatList).reads + (localLines.size.toLong() * 2L)
                }
                checksum += recent.size + toastActive.size
                assertTrue(recent.size <= WORLD_CHAT_MINI_FEED_LIMIT)
            }
            val elapsed = System.nanoTime() - t0
            assertTrue(checksum > 0L)
            return elapsed to totalVisits
        }

        fun runTailFirstPass(countVisits: Boolean): Pair<Long, Long> {
            val toastQueue = NearbyChatToastQueue()
            val coalescer = ChatAnnouncementCoalescer(throttleMs = 1_500L)
            assertTrue(toastQueue.ingest(initialWindow, mutedIds = mutedIds, nowMs = 1_000L).isEmpty())
            assertFalse(coalescer.ingest(initialWindow, mutedIds = mutedIds, entryFilter = { isWorldChatLocalKind(it.kind) }))
            var totalVisits = 0L
            var checksum = 0L
            val t0 = System.nanoTime()
            for (step in 0 until arrivalCount) {
                val raw = arrivalSnapshots[step]
                val entries: List<ChatEntry> = if (countVisits) CountingChatList(raw) else raw
                val recent = collectRecentLocalLines(entries, mutedIds)
                val nowMs = 10_000L + step * 100L
                val activeToasts = toastQueue.ingest(entries, mutedIds = mutedIds, nowMs = nowMs)
                if (coalescer.ingest(entries, mutedIds = mutedIds, entryFilter = { isWorldChatLocalKind(it.kind) })) {
                    val announced = coalescer.flush(nowMs)
                    if (announced != null) checksum += announced.length
                }
                if (countVisits) {
                    totalVisits += (entries as CountingChatList).reads
                }
                checksum += recent.size + activeToasts.size
                assertTrue(recent.size <= WORLD_CHAT_MINI_FEED_LIMIT)
            }
            val elapsed = System.nanoTime() - t0
            assertTrue(checksum > 0L)
            return elapsed to totalVisits
        }

        // Warmup
        repeat(3) {
            val _ = runBaselinePass(countVisits = false)
            val _ = runTailFirstPass(countVisits = false)
        }

        val (baselineNanos, _) = runBaselinePass(countVisits = false)
        val (tailFirstNanos, _) = runTailFirstPass(countVisits = false)
        val (_, baselineVisits) = runBaselinePass(countVisits = true)
        val (_, tailFirstVisits) = runTailFirstPass(countVisits = true)

        val baselineVisitsPerMsg = baselineVisits.toDouble() / arrivalCount
        val tailFirstVisitsPerMsg = tailFirstVisits.toDouble() / arrivalCount
        val baselineMs = baselineNanos / 1_000_000.0
        val tailFirstMs = tailFirstNanos / 1_000_000.0
        val speedup = baselineMs / tailFirstMs.coerceAtLeast(0.001)

        println(
            "BENCHMARK world_chat_bar_tail_scans_1000x500: " +
                "baseline=${"%.2f".format(baselineMs)}ms (${"%.1f".format(baselineVisitsPerMsg)} visits/msg) " +
                "tail_first=${"%.2f".format(tailFirstMs)}ms (${"%.1f".format(tailFirstVisitsPerMsg)} visits/msg) " +
                "speedup=${"%.1f".format(speedup)}x",
        )

        assertTrue(
            "Expected baseline to visit > 2,000 entries/msg, got $baselineVisitsPerMsg",
            baselineVisitsPerMsg > 2_000.0,
        )
        assertTrue(
            "Expected tail-first to visit < 40 entries/msg, got $tailFirstVisitsPerMsg",
            tailFirstVisitsPerMsg < 40.0,
        )
    }

    @Test
    fun parseViewerSlashCommandParsesPublicPrivateAndMalformedRollCommands() {
        val publicRoll = parseViewerSlashCommand("/roll 2d6+3")
        assertTrue(publicRoll is SlashCommandAction.RollDice)
        val pub = publicRoll as SlashCommandAction.RollDice
        assertFalse(pub.isPrivate)
        assertEquals(2, pub.spec.count)
        assertEquals(6, pub.spec.sides)
        assertEquals(3, pub.spec.modifier)

        // Bare /roll has no dice expression: parse rejects it and validation reports usage.
        assertNull(parseViewerSlashCommand("/roll"))
        assertEquals(
            "Usage: /roll [private] <NdS[+/-M]> (e.g. /roll 1d20+4)",
            validateSlashCommandError("/roll"),
        )

        val privateRoll = parseViewerSlashCommand("/roll private 1d20-2")
        assertTrue(privateRoll is SlashCommandAction.RollDice)
        val priv = privateRoll as SlashCommandAction.RollDice
        assertTrue(priv.isPrivate)
        assertEquals(1, priv.spec.count)
        assertEquals(20, priv.spec.sides)
        assertEquals(-2, priv.spec.modifier)

        val malformed = parseViewerSlashCommand("/roll notadice")
        assertNull(malformed)
        assertEquals(
            "Usage: /roll [private] <NdS[+/-M]> (e.g. /roll 1d20+4)",
            validateSlashCommandError("/roll notadice"),
        )
    }

    @Test
    fun pspXmbWorldChatAndToastsUseSingleFrostedPassAndKeepOpaqueFallback() {
        val palette = Palettes.ALL.first()
        val pspPack = LayoutPacks.PSP_XMB
        val colorScheme = buildLinkpointColorScheme(palette, pspPack)
        val extra = buildLinkpointExtraColors(palette, pspPack)
        val look = LookResolver.resolve(pspPack, colorScheme, extra)
        val chrome = LookResolver.worldChatChromeFor(pspPack.navChrome)

        assertEquals(WorldChatBarChromeStyle.PSP_XMB_FROSTED, chrome.barChromeStyle)
        assertEquals(NearbyChatToastChromeStyle.PSP_XMB_FROSTED, chrome.toastChromeStyle)
        assertFalse(worldChatBarChromeDelegatesToSurfaceTreatment(chrome.barChromeStyle))
        assertFalse(nearbyChatToastChromeDelegatesToSurfaceTreatment(chrome.toastChromeStyle))

        // Active frosted PSP_XMB chat bar (unfocused & focused): keeps non-pill inputShape, transparent inner surface,
        // no duplicate inner border or surface treatment, and restores focused glass rim tint.
        for (inputFocused in listOf(false, true)) {
            val activeConfig = resolveWorldChatBarSurfaceConfig(
                navChrome = NavChrome.PSP_XMB,
                look = look,
                inputFocused = inputFocused,
                glassEnabled = true,
            )
            assertEquals(look.inputShape, activeConfig.shape)
            assertNotEquals(CircleShape, activeConfig.shape)
            assertEquals(Color.Transparent, activeConfig.containerColor)
            assertNull(activeConfig.border)
            assertFalse(activeConfig.applySurfaceTreatment)
            assertEquals(look.liquidGlassForeground, activeConfig.contentColor)
            assertEquals(
                if (inputFocused) look.inputFocusedBorder else null,
                activeConfig.liquidGlassBorderColor,
            )

            val activePolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = look.surfaceTreatment,
                colorScheme = colorScheme,
                glassEnabled = true,
                resolvedContainerColor = activeConfig.containerColor,
                defaultBorder = look.panelBorder,
                callerBorder = activeConfig.border,
                useDefaultBorder = false,
            )
            assertFalse(
                "Active PSP_XMB chat bar must not run a second frosted shader pass inside ThemedSurface",
                activePolicy.useShaderBackdrop,
            )
            assertEquals(Color.Transparent, activePolicy.surfaceColor)
            assertNull(activePolicy.surfaceBorder)
        }

        // Opaque fallback (glassEnabled = false): preserves inputShape, opaque panelSurface, focus/unfocus border, and surface treatment.
        for (inputFocused in listOf(false, true)) {
            val noGlassConfig = resolveWorldChatBarSurfaceConfig(
                navChrome = NavChrome.PSP_XMB,
                look = look,
                inputFocused = inputFocused,
                glassEnabled = false,
            )
            val expectedBorder = look.borderStroke(
                color = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
            )
            assertEquals(look.inputShape, noGlassConfig.shape)
            assertEquals(look.panelSurface.copy(alpha = 1f), noGlassConfig.containerColor)
            assertEquals(1f, noGlassConfig.containerColor.alpha, 0.001f)
            assertEquals(expectedBorder, noGlassConfig.border)
            assertTrue(noGlassConfig.applySurfaceTreatment)
            assertNull(noGlassConfig.contentColor)
            assertNull(noGlassConfig.liquidGlassBorderColor)

            val noGlassPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = look.surfaceTreatment,
                colorScheme = colorScheme,
                glassEnabled = false,
                resolvedContainerColor = noGlassConfig.containerColor,
                defaultBorder = look.panelBorder,
                callerBorder = noGlassConfig.border,
                useDefaultBorder = false,
            )
            assertFalse(noGlassPolicy.useShaderBackdrop)
            assertEquals(noGlassConfig.containerColor.copy(alpha = 1f), noGlassPolicy.surfaceColor)
            assertEquals(expectedBorder, noGlassPolicy.surfaceBorder)
        }

        // Recessed mode returns early and keeps recessed colors/shape intact.
        val recessedConfig = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.PSP_XMB,
            look = look,
            inputFocused = false,
            glassEnabled = true,
            colorScheme = colorScheme,
            recessed = true,
        )
        assertEquals(look.inputShape, recessedConfig.shape)
        assertNotEquals(Color.Transparent, recessedConfig.containerColor)
        assertFalse(recessedConfig.applySurfaceTreatment)
        assertNull(recessedConfig.liquidGlassBorderColor)

        // NearbyChatOverlayStrip toast policy: single frosted pass when glassEnabled=true, opaque fallback when glassEnabled=false.
        assertFalse(resolveNearbyChatToastApplySurfaceTreatment(NavChrome.PSP_XMB))
        assertFalse(
            resolveNearbyChatToastApplySurfaceTreatment(
                navChrome = NavChrome.PSP_XMB,
                toastChromeStyle = chrome.toastChromeStyle,
                glassEnabled = true,
            ),
        )
        assertTrue(
            resolveNearbyChatToastApplySurfaceTreatment(
                navChrome = NavChrome.PSP_XMB,
                toastChromeStyle = chrome.toastChromeStyle,
                glassEnabled = false,
            ),
        )
        assertTrue(
            resolveNearbyChatToastApplySurfaceTreatment(
                navChrome = NavChrome.PSP_XMB,
                toastChromeStyle = chrome.toastChromeStyle,
                glassEnabled = true,
                highContrast = true,
            ),
        )
        assertTrue(
            resolveNearbyChatToastApplySurfaceTreatment(
                navChrome = NavChrome.PSP_XMB,
                toastChromeStyle = chrome.toastChromeStyle,
                glassEnabled = false,
                highContrast = true,
            ),
        )
        val highContrastLook = LookResolver.resolve(
            layout = pspPack,
            colorScheme = buildLinkpointColorScheme(palette, pspPack, highContrast = true),
            extra = buildLinkpointExtraColors(palette, pspPack, highContrast = true),
            highContrast = true,
        )
        for (age in 0..2) {
            assertEquals(
                1f,
                resolveNearbyChatToastSurfaceAlpha(pack = pspPack, look = look, ageFromNewest = age, highContrast = true),
                0.0001f,
            )
            assertEquals(
                1f,
                resolveNearbyChatToastSurfaceAlpha(pack = pspPack, look = highContrastLook, ageFromNewest = age),
                0.0001f,
            )
        }

        val toastBorder = look.borderStroke(color = look.inputUnfocusedBorder)
        val activeToastPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = look.surfaceTreatment,
            colorScheme = colorScheme,
            glassEnabled = true,
            resolvedContainerColor = Color.Transparent,
            defaultBorder = look.panelBorder,
            callerBorder = toastBorder,
            useDefaultBorder = false,
        )
        assertFalse(
            "Active PSP_XMB frosted toast must not run a second frosted shader pass inside ThemedSurface",
            activeToastPolicy.useShaderBackdrop,
        )
        assertEquals(Color.Transparent, activeToastPolicy.surfaceColor)
        assertEquals(toastBorder, activeToastPolicy.surfaceBorder)

        val opaqueToastContainer = look.panelSurface.copy(alpha = 0.88f)
        val noGlassToastPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = look.surfaceTreatment,
            colorScheme = colorScheme,
            glassEnabled = false,
            resolvedContainerColor = opaqueToastContainer,
            defaultBorder = look.panelBorder,
            callerBorder = toastBorder,
            useDefaultBorder = false,
        )
        assertFalse(noGlassToastPolicy.useShaderBackdrop)
        assertEquals(opaqueToastContainer.copy(alpha = 1f), noGlassToastPolicy.surfaceColor)
        assertEquals(toastBorder, noGlassToastPolicy.surfaceBorder)
    }

    @Test
    fun buildResidentCameraFocusTargetResolvesSeatedAvatarWorldTransformAndFallbacks() {
        val nowNanos = 1_000_000_000L
        val scene = SceneStore(clockNanos = { nowNanos })
        val seatedId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val unresolvedId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val absentId = UUID.fromString("33333333-4444-5555-6666-777777777777")

        // 1. Seated avatar with a resolved seat prim parent: must compose parent world transform
        // rather than returning raw parent-local sit offset near the region origin.
        val seatPos = Vec3(140f, 165f, 32f)
        val sitOffset = Vec3(0.15f, -0.25f, 0.55f)
        scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000100"),
                pcode = PCode.PRIM,
                position = seatPos,
                rotation = Quat.IDENTITY,
                motionTimestampNanos = nowNanos,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = seatedId,
                pcode = PCode.AVATAR,
                parentId = 100L,
                position = sitOffset,
                rotation = Quat.IDENTITY,
                motionTimestampNanos = nowNanos,
            ),
        )

        val resolvedTarget = buildResidentCameraFocusTarget(
            scene = scene,
            residentId = seatedId,
            fallbackX = 140f,
            fallbackY = 165f,
            fallbackZ = 32f,
            displayName = "Seated Resident",
        )
        assertEquals(seatPos.x + sitOffset.x, resolvedTarget.fallbackPosition.x, 1e-3f)
        assertEquals(seatPos.y + sitOffset.y, resolvedTarget.fallbackPosition.y, 1e-3f)
        assertEquals(seatPos.z + sitOffset.z, resolvedTarget.fallbackPosition.z, 1e-3f)
        assertEquals(200L, resolvedTarget.localId)
        assertEquals(seatedId, resolvedTarget.fullId)
        assertEquals("Seated Resident", resolvedTarget.displayName)
        assertTrue(resolvedTarget.isTrackedEntity)

        // 2. Seated avatar whose seat prim parent is missing from SceneStore:
        // interpolatedWorldTransform returns null, so must fall back to coarse region coords
        // instead of raw parent-local sit offset.
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = unresolvedId,
                pcode = PCode.AVATAR,
                parentId = 999L,
                position = Vec3(0.1f, 0.2f, 0.5f),
                rotation = Quat.IDENTITY,
                motionTimestampNanos = nowNanos,
            ),
        )

        val unresolvedTarget = buildResidentCameraFocusTarget(
            scene = scene,
            residentId = unresolvedId,
            fallbackX = 180f,
            fallbackY = 92f,
            fallbackZ = 28f,
            displayName = "   ",
        )
        assertEquals(Vec3(180f, 92f, 28f), unresolvedTarget.fallbackPosition)
        assertEquals(201L, unresolvedTarget.localId)
        assertEquals(unresolvedId, unresolvedTarget.fullId)
        assertNull(unresolvedTarget.displayName)
        assertTrue(unresolvedTarget.isTrackedEntity)

        // 3. Resident absent from SceneStore: localId is null, fullId remains set so CameraRig
        // can track the avatar once it loads, and fallbackPosition uses coarse region coords.
        val absentTarget = buildResidentCameraFocusTarget(
            scene = scene,
            residentId = absentId,
            fallbackX = 64f,
            fallbackY = 210f,
            fallbackZ = 40f,
            displayName = "Distant Resident",
        )
        assertEquals(Vec3(64f, 210f, 40f), absentTarget.fallbackPosition)
        assertNull(absentTarget.localId)
        assertEquals(absentId, absentTarget.fullId)
        assertEquals("Distant Resident", absentTarget.displayName)
        assertTrue(absentTarget.isTrackedEntity)
    }

    @Test
    fun lookAtSlashCommandPassesResolvedWorldTransformAndEntityIdsForSeatedAndAbsentResidents() = runBlocking {
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val scope = liveIoTestScope()
        val grid = MockGrid().start()
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val login = LoginClient.login(
                http,
                LoginRequest(
                    grid = Grid("local", "MockGrid", grid.loginUrl),
                    username = "Slash Tester",
                    password = "secret",
                    deviceId = "dev-slash-lookat-seated",
                ),
            )
            session.connect(login)

            val visiting = withTimeout(5_000L) {
                session.nearby.first { list ->
                    list.any { it.name == "Visiting Avatar" }
                }
            }.first { it.name == "Visiting Avatar" }

            // Case 1: Resident absent from SceneStore -> coarse coords + fullId set, localId null.
            session.scene.clear()
            var captured: CameraFocusTarget? = null
            val absentResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/lookat Visiting",
                onFocusCameraTarget = { captured = it },
            )
            assertTrue("Expected Status for /lookat, got $absentResult", absentResult is SlashCommandDispatchResult.Status)
            assertEquals(
                CameraFocusTarget(
                    fallbackPosition = Vec3(visiting.x.toFloat(), visiting.y.toFloat(), visiting.z.toFloat()),
                    localId = null,
                    fullId = visiting.id,
                    displayName = visiting.name,
                ),
                captured,
            )

            // Case 2: Resident seated on a seat prim in SceneStore -> composed world coords + IDs.
            val seatPos = Vec3(150f, 175f, 34f)
            val sitOffset = Vec3(0.2f, -0.3f, 0.6f)
            session.scene.putForTest(
                SimObject(
                    localId = 700L,
                    fullId = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000700"),
                    pcode = PCode.PRIM,
                    position = seatPos,
                    rotation = Quat.IDENTITY,
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = 701L,
                    fullId = visiting.id,
                    pcode = PCode.AVATAR,
                    parentId = 700L,
                    position = sitOffset,
                    rotation = Quat.IDENTITY,
                ),
            )
            captured = null
            val seatedResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/lookat Visiting",
                onFocusCameraTarget = { captured = it },
            )
            assertTrue("Expected Status for seated /lookat, got $seatedResult", seatedResult is SlashCommandDispatchResult.Status)
            val seatedFocus = assertNotNull(captured).let { captured!! }
            assertEquals(seatPos.x + sitOffset.x, seatedFocus.fallbackPosition.x, 1e-3f)
            assertEquals(seatPos.y + sitOffset.y, seatedFocus.fallbackPosition.y, 1e-3f)
            assertEquals(seatPos.z + sitOffset.z, seatedFocus.fallbackPosition.z, 1e-3f)
            assertEquals(701L, seatedFocus.localId)
            assertEquals(visiting.id, seatedFocus.fullId)
            assertEquals(visiting.name, seatedFocus.displayName)

            // Case 3: Resident seated on a missing seat prim -> coarse coords (not sit offset) + IDs.
            session.scene.clear()
            session.scene.putForTest(
                SimObject(
                    localId = 702L,
                    fullId = visiting.id,
                    pcode = PCode.AVATAR,
                    parentId = 9999L,
                    position = sitOffset,
                    rotation = Quat.IDENTITY,
                ),
            )
            captured = null
            val unresolvedResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/lookat Visiting",
                onFocusCameraTarget = { captured = it },
            )
            assertTrue("Expected Status for unresolved-parent /lookat, got $unresolvedResult", unresolvedResult is SlashCommandDispatchResult.Status)
            assertEquals(
                CameraFocusTarget(
                    fallbackPosition = Vec3(visiting.x.toFloat(), visiting.y.toFloat(), visiting.z.toFloat()),
                    localId = 702L,
                    fullId = visiting.id,
                    displayName = visiting.name,
                ),
                captured,
            )

            session.logout()
        } finally {
            scope.cancel()
            grid.close()
        }
    }

    @Test
    fun skeuomorphHighContrastCollapsesWorldChatBarCardElevationToZero() {
        for (palette in listOf(Palettes.ALL.first { it.light }, Palettes.ALL.first { !it.light })) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
            val standardLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, cs, extra, highContrast = false)
            val highContrastLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, cs, extra, highContrast = true)

            assertEquals("Standard Skeuomorph cardElevation must be 2.dp (${palette.key})", 2.dp, standardLook.cardElevation)
            assertEquals("High-contrast Skeuomorph cardElevation must be 0.dp (${palette.key})", 0.dp, highContrastLook.cardElevation)
            assertEquals("High-contrast Skeuomorph cardTonalElevation must be 0.dp (${palette.key})", 0.dp, highContrastLook.cardTonalElevation)
        }
    }
}

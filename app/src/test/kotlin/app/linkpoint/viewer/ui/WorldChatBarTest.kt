package app.linkpoint.viewer.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}

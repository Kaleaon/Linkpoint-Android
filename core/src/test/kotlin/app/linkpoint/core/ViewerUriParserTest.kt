package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.core.tools.ViewerGroupVerb
import app.linkpoint.core.tools.ViewerUriAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ViewerUriParserTest {
    private val sampleAgentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val sampleGroupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val sampleParcelId = UUID.fromString("99999999-8888-7777-6666-555555555555")

    @Test
    fun parsesTeleportAndWorldmapActionsAcrossSchemes() {
        assertEquals(
            ViewerUriAction.Teleport(SlurlDestination("Ahern", 128, 128, 25)),
            SlurlParser.parseAction("secondlife://Ahern/128/128/25"),
        )
        assertEquals(
            ViewerUriAction.Teleport(SlurlDestination("Welcome Hub", 100, 200, 35)),
            SlurlParser.parseAction("secondlife:///app/teleport/Welcome%20Hub/100/200/35"),
        )
        assertEquals(
            ViewerUriAction.WorldMap(SlurlDestination("Sandbox Cordova", 42, 88, 30)),
            SlurlParser.parseAction("sl:///app/worldmap/Sandbox%20Cordova/42/88/30"),
        )
        assertEquals(
            ViewerUriAction.Teleport(SlurlDestination("Wright Plaza", 128, 128, 24, gridHost = "grid.osgrid.org:8002")),
            SlurlParser.parseAction("hop://grid.osgrid.org:8002/Wright%20Plaza/128/128/24"),
        )
        assertEquals(
            ViewerUriAction.WorldMap(SlurlDestination("Welcome", 128, 128, 25, gridHost = "grid.kitely.com:8002")),
            SlurlParser.parseAction("hop://grid.kitely.com:8002/app/worldmap/Welcome/128/128/25"),
        )
        assertEquals(
            ViewerUriAction.Teleport(SlurlDestination("Bay City", 128, 64, 25)),
            SlurlParser.parseAction("https://maps.secondlife.com/secondlife/Bay%20City/128/64/25?title=Bay"),
        )
    }

    @Test
    fun parsesAgentGroupParcelAndChatAppUris() {
        assertEquals(
            ViewerUriAction.Agent(sampleAgentId, ViewerAgentVerb.ABOUT),
            SlurlParser.parseAction("secondlife:///app/agent/$sampleAgentId/about"),
        )
        assertEquals(
            ViewerUriAction.Agent(sampleAgentId, ViewerAgentVerb.INSPECT),
            SlurlParser.parseAction("sl:///app/agent/$sampleAgentId/inspect"),
        )
        assertEquals(
            ViewerUriAction.Agent(sampleAgentId, ViewerAgentVerb.IM),
            SlurlParser.parseAction("secondlife:///app/agent/$sampleAgentId/im"),
        )
        assertEquals(
            ViewerUriAction.Group(sampleGroupId, ViewerGroupVerb.ABOUT),
            SlurlParser.parseAction("secondlife:///app/group/$sampleGroupId/about"),
        )
        assertEquals(
            ViewerUriAction.Group(sampleGroupId, ViewerGroupVerb.INSPECT),
            SlurlParser.parseAction("secondlife:///app/group/$sampleGroupId/inspect"),
        )
        assertEquals(
            ViewerUriAction.Group(sampleGroupId, ViewerGroupVerb.CHAT, gridHost = "grid.example.org:8002"),
            SlurlParser.parseAction("hop://grid.example.org:8002/app/group/$sampleGroupId/chat"),
        )
        assertEquals(
            ViewerUriAction.Parcel(sampleParcelId),
            SlurlParser.parseAction("secondlife:///app/parcel/$sampleParcelId/about"),
        )
        assertEquals(
            ViewerUriAction.Chat(channel = 0, message = "hello world"),
            SlurlParser.parseAction("secondlife:///app/chat/0/hello%20world"),
        )
        assertEquals(
            ViewerUriAction.Chat(channel = -42, message = "cmd/sub arg"),
            SlurlParser.parseAction("sl:///app/chat/-42/cmd/sub%20arg"),
        )
    }

    @Test
    fun parsesWebUrlsAndRejectsMalformedUris() {
        assertEquals(
            ViewerUriAction.WebUrl("https://events.secondlife.com/live?day=1", "events.secondlife.com"),
            SlurlParser.parseAction("https://events.secondlife.com/live?day=1"),
        )
        assertEquals(
            ViewerUriAction.WebUrl("http://example.org:8080/docs", "example.org"),
            SlurlParser.parseAction("http://example.org:8080/docs"),
        )

        // Malformed / unsupported URIs
        assertNull(SlurlParser.parseAction(""))
        assertNull(SlurlParser.parseAction("javascript:alert(1)"))
        assertNull(SlurlParser.parseAction("file:///etc/passwd"))
        assertNull(SlurlParser.parseAction("https:///missing-host"))
        assertNull(SlurlParser.parseAction("secondlife:///app/agent/not-a-uuid/about"))
        assertNull(SlurlParser.parseAction("secondlife:///app/agent/1-2-3-4-5/about"))
        assertNull(SlurlParser.parseAction("secondlife:///app/agent/00000000-0000-0000-0000-000000000000/about"))
        assertNull(SlurlParser.parseAction("secondlife:///app/agent/$sampleAgentId/unknown"))
        assertNull(SlurlParser.parseAction("secondlife:///app/group/$sampleGroupId/delete"))
        assertNull(SlurlParser.parseAction("secondlife:///app/group/$sampleGroupId/join"))
        assertNull(SlurlParser.parseAction("secondlife:///app/parcel/$sampleParcelId/inspect"))
        assertNull(SlurlParser.parseAction("secondlife:///app/chat/notanint/hello"))
        assertNull(SlurlParser.parseAction("secondlife:///app/chat/0/   "))
        assertNull(SlurlParser.parseAction("secondlife:///app/chat/0/%ZZ"))
        assertNull(SlurlParser.parseAction("secondlife:///app/inventory/$sampleParcelId/open"))
        assertNull(SlurlParser.parseAction("secondlife:///app/experience/$sampleParcelId/about"))
        assertNull(SlurlParser.parseAction("secondlife:///app/place/$sampleParcelId/inspect"))
        assertNull(SlurlParser.parseAction("secondlife:///app/classified/$sampleParcelId/edit"))
        assertNull(SlurlParser.parseAction("secondlife:///app/event/0/about"))
        assertNull(SlurlParser.parseAction("secondlife:///app/event/-5/about"))
        assertNull(SlurlParser.parseAction("secondlife:///app/event/notanumber/about"))
        assertNull(SlurlParser.parseAction("secondlife:///app/objectim/not-a-uuid?name=Box"))
        assertNull(SlurlParser.parseAction("hop://grid.osgrid.org:8002/"))
    }

    @Test
    fun parsesExtendedAgentVerbsAndInlineNameTokens() {
        val expectedVerbs =
            listOf(
                "pay" to ViewerAgentVerb.PAY,
                "offerteleport" to ViewerAgentVerb.OFFER_TELEPORT,
                "requestfriend" to ViewerAgentVerb.REQUEST_FRIEND,
                "removefriend" to ViewerAgentVerb.REMOVE_FRIEND,
                "mute" to ViewerAgentVerb.MUTE,
                "unmute" to ViewerAgentVerb.UNMUTE,
                "mention" to ViewerAgentVerb.MENTION,
                "completename" to ViewerAgentVerb.COMPLETE_NAME,
                "legacyname" to ViewerAgentVerb.LEGACY_NAME,
                "displayname" to ViewerAgentVerb.DISPLAY_NAME,
                "username" to ViewerAgentVerb.USERNAME,
            )
        for ((token, verb) in expectedVerbs) {
            assertEquals(
                ViewerUriAction.Agent(sampleAgentId, verb),
                SlurlParser.parseAction("secondlife:///app/agent/$sampleAgentId/$token"),
            )
        }
        assertTrue(ViewerAgentVerb.PAY.requiresConfirmation)
        assertTrue(ViewerAgentVerb.OFFER_TELEPORT.requiresConfirmation)
        assertTrue(ViewerAgentVerb.REQUEST_FRIEND.requiresConfirmation)
        assertTrue(ViewerAgentVerb.REMOVE_FRIEND.requiresConfirmation)
        assertTrue(ViewerAgentVerb.MUTE.requiresConfirmation)
        assertTrue(ViewerAgentVerb.UNMUTE.requiresConfirmation)
        assertTrue(ViewerAgentVerb.COMPLETE_NAME.isNameToken)
        assertTrue(ViewerAgentVerb.LEGACY_NAME.isNameToken)
        assertTrue(ViewerAgentVerb.DISPLAY_NAME.isNameToken)
        assertTrue(ViewerAgentVerb.USERNAME.isNameToken)
        assertTrue(ViewerAgentVerb.MENTION.isNameToken)
    }

    @Test
    fun parsesObjectImInventoryExperienceRegionPlaceClassifiedEventAndUnsupportedCommands() {
        val objectId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val itemId = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val expId = UUID.fromString("44444444-5555-6666-7777-888888888888")
        val classifiedId = UUID.fromString("55555555-6666-7777-8888-999999999999")

        assertEquals(
            ViewerUriAction.ObjectIm(
                objectId = objectId,
                name = "Aurora Boutique Vendor",
                ownerId = sampleAgentId,
                slurl = SlurlDestination("Welcome Hub", 100, 200, 35),
                rawSlurl = "Welcome Hub/100/200/35",
                groupOwned = true,
            ),
            SlurlParser.parseAction(
                "secondlife:///app/objectim/$objectId?name=Aurora%20Boutique%20Vendor&owner=$sampleAgentId&slurl=Welcome%20Hub/100/200/35&groupowned=true",
            ),
        )

        // Sanitizes control & bidi override characters in objectim name (newlines collapse to space)
        val sanitizedObjectIm =
            SlurlParser.parseAction(
                "secondlife:///app/objectim/$objectId?name=Spoof%0A%0D%E2%80%AEVendor&owner=$sampleAgentId",
            ) as ViewerUriAction.ObjectIm
        assertEquals("Spoof Vendor", sanitizedObjectIm.name)
        assertEquals(false, sanitizedObjectIm.groupOwned)

        assertEquals(
            ViewerUriAction.Inventory(itemId),
            SlurlParser.parseAction("secondlife:///app/inventory/$itemId/select"),
        )
        assertEquals(
            ViewerUriAction.Experience(expId),
            SlurlParser.parseAction("secondlife:///app/experience/$expId/profile"),
        )
        assertEquals(
            ViewerUriAction.Region(SlurlDestination("Welcome Hub", 128, 128, 30)),
            SlurlParser.parseAction("secondlife:///app/region/Welcome%20Hub"),
        )
        assertEquals(
            ViewerUriAction.Place(sampleParcelId),
            SlurlParser.parseAction("secondlife:///app/place/$sampleParcelId/about"),
        )
        assertEquals(
            ViewerUriAction.Classified(classifiedId),
            SlurlParser.parseAction("secondlife:///app/classified/$classifiedId/about"),
        )
        assertEquals(
            ViewerUriAction.Event(482910L),
            SlurlParser.parseAction("secondlife:///app/event/482910/about"),
        )
        assertEquals(
            ViewerUriAction.UnsupportedAppCommand(command = "unknown"),
            SlurlParser.parseAction("secondlife:///app/unknown/foo"),
        )
        assertEquals(
            ViewerUriAction.UnsupportedAppCommand(command = "thirdpartycmd", gridHost = "grid.example.org:8002"),
            SlurlParser.parseAction("hop://grid.example.org:8002/app/ThirdPartyCmd/bar"),
        )
    }

    @Test
    fun extractsBracketedLabeledSlurlsWithSanitizationAndLengthCap() {
        val longLabel = "A".repeat(120)
        val text =
            "Visit [secondlife://Ahern/128/128/25 Crystal\u202E Plaza\tMarket] or " +
                "[secondlife:///app/agent/$sampleAgentId/pay $longLabel] and plain secondlife:///app/region/Ahern."
        val links = SlurlParser.extractInlineLinks(text)
        assertEquals(3, links.size)

        assertEquals("secondlife://Ahern/128/128/25", links[0].rawUri)
        assertEquals("Crystal Plaza Market", links[0].customLabel)
        assertTrue(links[0].action is ViewerUriAction.Teleport)

        assertEquals("secondlife:///app/agent/$sampleAgentId/pay", links[1].rawUri)
        assertEquals(SlurlParser.MAX_INLINE_LABEL_LENGTH, links[1].customLabel?.length)
        assertTrue(links[1].customLabel?.endsWith("\u2026") == true)
        assertEquals(ViewerUriAction.Agent(sampleAgentId, ViewerAgentVerb.PAY), links[1].action)

        assertEquals("secondlife:///app/region/Ahern", links[2].rawUri)
        assertNull(links[2].customLabel)
        assertTrue(links[2].action is ViewerUriAction.Region)
    }

    @Test
    fun resolvesBuiltInAndSavedCustomGridHosts() {
        val customGrids =
            listOf(
                Grid(
                    key = "custom_nebula",
                    label = "Nebula Grid",
                    loginUrl = "http://login.nebulagrid.example:8002/",
                    gridInfoUrl = "http://info.nebulagrid.example:8002/get_grid_info",
                ),
                Grid(
                    key = "custom_lan",
                    label = "LAN Sim",
                    loginUrl = "http://192.168.1.42:9000/",
                ),
            )

        // Built-in grids still resolve first
        assertEquals("osgrid", SlurlParser.resolveGridKey("grid.osgrid.org:8002", customGrids))
        assertEquals("kitely", SlurlParser.resolveGridKey("grid.kitely.com:8002", customGrids))
        assertEquals("aditi", SlurlParser.resolveGridKey("util.aditi.lindenlab.com", customGrids))
        assertEquals("agni", SlurlParser.resolveGridKey("maps.secondlife.com", customGrids))

        // Saved custom grids match by exact login host, gridInfo host, IP, and grid./login. domain equivalence
        assertEquals("custom_nebula", SlurlParser.resolveGridKey("login.nebulagrid.example:8002", customGrids))
        assertEquals("custom_nebula", SlurlParser.resolveGridKey("info.nebulagrid.example", customGrids))
        assertEquals("custom_nebula", SlurlParser.resolveGridKey("grid.nebulagrid.example:8002", customGrids))
        assertEquals("custom_nebula", SlurlParser.resolveGridKey("nebulagrid.example:8002", customGrids))
        assertEquals("custom_lan", SlurlParser.resolveGridKey("192.168.1.42:9000", customGrids))

        // Unknown host returns null
        assertNull(SlurlParser.resolveGridKey("unknown.example.net:8002", customGrids))
        assertNull(SlurlParser.resolveGridKey(null, customGrids))
    }

    @Test
    fun extractsInlineLinksWithPunctuationTrimming() {
        val text =
            "Meet at (secondlife://Ahern/128/128/25), join secondlife:///app/group/$sampleGroupId/about, " +
                "or see https://en.wikipedia.org/wiki/Second_Life_(game)!"
        val links = SlurlParser.extractInlineLinks(text)
        assertEquals(3, links.size)
        assertEquals("secondlife://Ahern/128/128/25", links[0].rawUri)
        assertTrue(links[0].action is ViewerUriAction.Teleport)
        assertEquals("secondlife:///app/group/$sampleGroupId/about", links[1].rawUri)
        assertTrue(links[1].action is ViewerUriAction.Group)
        assertEquals("https://en.wikipedia.org/wiki/Second_Life_(game)", links[2].rawUri)
        assertTrue(links[2].action is ViewerUriAction.WebUrl)
    }

    @Test
    fun parsesLocalCoordinatesTuplesClampsRangesAndRejectsRegionSlurls() {
        // Supported 3-value formats
        assertEquals(LocalCoordinates(112, 44, 51), SlurlParser.parseLocalCoordinates("<112, 44, 51>"))
        assertEquals(LocalCoordinates(112, 44, 51), SlurlParser.parseLocalCoordinates("112, 44, 51"))
        assertEquals(LocalCoordinates(112, 44, 51), SlurlParser.parseLocalCoordinates("112/44/51"))
        assertEquals(LocalCoordinates(112, 44, 51), SlurlParser.parseLocalCoordinates(" < 112 , 44 , 51 > "))

        // Supported 2-value formats default Z to 20
        assertEquals(LocalCoordinates(112, 44, 20), SlurlParser.parseLocalCoordinates("<112, 44>"))
        assertEquals(LocalCoordinates(112, 44, 20), SlurlParser.parseLocalCoordinates("112, 44"))
        assertEquals(LocalCoordinates(112, 44, 20), SlurlParser.parseLocalCoordinates("112/44"))

        // Out-of-range clamping and decimal rounding
        assertEquals(LocalCoordinates(0, 255, 4096), SlurlParser.parseLocalCoordinates("<-5, 300, 5000>"))
        assertEquals(LocalCoordinates(0, 0, 0), SlurlParser.parseLocalCoordinates("-10, -20, -30"))
        assertEquals(LocalCoordinates(112, 45, 51), SlurlParser.parseLocalCoordinates("112.4, 44.6, 51.2"))

        // Reject region-prefixed SLurls, URIs, single numbers, mixed separators, and unbalanced brackets
        assertNull(SlurlParser.parseLocalCoordinates(""))
        assertNull(SlurlParser.parseLocalCoordinates("112"))
        assertNull(SlurlParser.parseLocalCoordinates("Da Boom"))
        assertNull(SlurlParser.parseLocalCoordinates("Da Boom/112/44/51"))
        assertNull(SlurlParser.parseLocalCoordinates("Ahern/128/128/30"))
        assertNull(SlurlParser.parseLocalCoordinates("secondlife://Ahern/128/128/30"))
        assertNull(SlurlParser.parseLocalCoordinates("112, 44/51"))
        assertNull(SlurlParser.parseLocalCoordinates("<112, 44, 51"))
        assertNull(SlurlParser.parseLocalCoordinates("112, 44, 51>"))
        assertNull(SlurlParser.parseLocalCoordinates("1/2/3/4"))

        // Strict parseUrl remains unchanged for bare coordinate tuples
        assertNull(SlurlParser.parseUrl("<112, 44, 51>"))
        assertNull(SlurlParser.parseUrl("112, 44, 51"))
        assertNull(SlurlParser.parseUrl("112/44/51"))
    }
}

package app.linkpoint.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PairingPayloadCodecTest {
    @Test
    fun `round-trips secondlife and hop SLURLs`() {
        val encodedSl = PairingPayloadCodec.encodeSlurl("Ahern Plaza", 128, 64, 30)
        assertEquals("secondlife://Ahern%20Plaza/128/64/30", encodedSl)

        val parsedSl = PairingPayloadCodec.parse(encodedSl!!) as? PairingPayload.Slurl
        assertNotNull(parsedSl)
        assertFalse(parsedSl!!.containsSecrets)
        assertEquals("Ahern Plaza", parsedSl.destination?.region)
        assertEquals(128, parsedSl.destination?.x)
        assertEquals(64, parsedSl.destination?.y)
        assertEquals(30, parsedSl.destination?.z)

        val encodedHop = PairingPayloadCodec.encodeSlurl("Sandbox", 10, 20, 40, gridHost = "hg.osgrid.org:80")
        assertEquals("hop://hg.osgrid.org:80/Sandbox/10/20/40", encodedHop)
        val parsedHop = PairingPayloadCodec.parse(encodedHop!!) as? PairingPayload.Slurl
        assertNotNull(parsedHop)
        assertEquals("Sandbox", parsedHop!!.destination?.region)
        assertEquals("hg.osgrid.org:80", parsedHop.destination?.gridHost)
    }

    @Test
    fun `parses web map SLURLs and rejects arbitrary web URLs`() {
        val webSlurl = PairingPayloadCodec.parse("https://maps.secondlife.com/secondlife/Help%20Island/128/128/25")
        assertTrue(webSlurl is PairingPayload.Slurl)
        assertEquals("Help Island", (webSlurl as PairingPayload.Slurl).destination?.region)

        assertNull(PairingPayloadCodec.parse("https://example.com/not-a-slurl"))
        assertNull(PairingPayloadCodec.parse("http://192.168.1.42:9000/"))
        assertNull(PairingPayloadCodec.parse("not a valid payload"))
    }

    @Test
    fun `round-trips RFC 1918 LAN Local Region invite`() {
        val encoded =
            PairingPayloadCodec.encodeLocalRegion(
                loginUrl = "http://192.168.1.42:9000/",
                inviteCode = "48291037",
                label = "Living Room Sim",
            )
        assertNotNull(encoded)
        assertTrue(encoded!!.startsWith("linkpoint://pair/local-region?"))

        val parsed = PairingPayloadCodec.parse(encoded) as? PairingPayload.LocalRegion
        assertNotNull(parsed)
        assertTrue(parsed!!.containsSecrets)
        assertEquals("http://192.168.1.42:9000/", parsed.loginUrl)
        assertEquals("48291037", parsed.inviteCode)
        assertEquals("Living Room Sim", parsed.label)
    }

    @Test
    fun `accepts all RFC 1918 private LAN ranges and rejects loopback and public hosts`() {
        assertTrue(PairingPayloadCodec.isPrivateLanHost("10.0.0.1"))
        assertTrue(PairingPayloadCodec.isPrivateLanHost("172.16.0.1"))
        assertTrue(PairingPayloadCodec.isPrivateLanHost("172.31.255.254"))
        assertTrue(PairingPayloadCodec.isPrivateLanHost("192.168.0.1"))

        assertFalse(PairingPayloadCodec.isPrivateLanHost("127.0.0.1"))
        assertFalse(PairingPayloadCodec.isPrivateLanHost("localhost"))
        assertFalse(PairingPayloadCodec.isPrivateLanHost("172.15.0.1"))
        assertFalse(PairingPayloadCodec.isPrivateLanHost("172.32.0.1"))
        assertFalse(PairingPayloadCodec.isPrivateLanHost("169.254.1.1"))
        assertFalse(PairingPayloadCodec.isPrivateLanHost("8.8.8.8"))
        assertFalse(PairingPayloadCodec.isPrivateLanHost("grid.example.org"))

        // Encoding and parsing both reject loopback and public hosts
        assertNull(PairingPayloadCodec.encodeLocalRegion("http://127.0.0.1:9000/", "48291037"))
        assertNull(PairingPayloadCodec.encodeLocalRegion("http://8.8.8.8:9000/", "48291037"))
        assertNull(
            PairingPayloadCodec.parse(
                "linkpoint://pair/local-region?loginUrl=http%3A%2F%2F127.0.0.1%3A9000%2F&inviteCode=48291037",
            ),
        )
        assertNull(
            PairingPayloadCodec.parse(
                "linkpoint://pair/local-region?loginUrl=http%3A%2F%2F198.51.100.10%3A9000%2F&inviteCode=48291037",
            ),
        )
        assertNull(
            PairingPayloadCodec.parse(
                "linkpoint://pair/local-region?loginUrl=http%3A%2F%2F192.168.1.42%3A9000%2F",
            ),
        )
    }

    @Test
    fun `defaults MCP QR payload to endpoint and TLS only without secrets`() {
        val defaultEncoded =
            PairingPayloadCodec.encodeMcp(
                endpointUrl = "https://192.168.1.42:8443/mcp",
                transport = McpTransport.STREAMABLE_HTTP,
                tlsFingerprintSha256 = "9F:4A:2C:8E:1B:7D:3A:0F",
                bearerToken = "super-secret-bearer-token",
                relayToken = "super-secret-relay-token",
            )
        assertNotNull(defaultEncoded)
        assertFalse(defaultEncoded!!.contains("super-secret-bearer-token"))
        assertFalse(defaultEncoded.contains("super-secret-relay-token"))

        val parsedDefault = PairingPayloadCodec.parse(defaultEncoded) as? PairingPayload.McpClient
        assertNotNull(parsedDefault)
        assertFalse(parsedDefault!!.containsSecrets)
        assertEquals("https://192.168.1.42:8443/mcp", parsedDefault.endpointUrl)
        assertEquals(McpTransport.STREAMABLE_HTTP, parsedDefault.transport)
        assertEquals("9F:4A:2C:8E:1B:7D:3A:0F", parsedDefault.tlsFingerprintSha256)
        assertNull(parsedDefault.bearerToken)
        assertNull(parsedDefault.relayToken)
    }

    @Test
    fun `round-trips MCP QR payload with opt-in secret tokens`() {
        val secretEncoded =
            PairingPayloadCodec.encodeMcp(
                endpointUrl = "wss://relay.example.org/mcp",
                transport = McpTransport.WEBSOCKET_RELAY,
                bearerToken = "bearer-abc-123",
                relayToken = "relay-xyz-789",
                includeSecrets = true,
            )
        assertNotNull(secretEncoded)

        val parsed = PairingPayloadCodec.parse(secretEncoded!!) as? PairingPayload.McpClient
        assertNotNull(parsed)
        assertTrue(parsed!!.containsSecrets)
        assertEquals("wss://relay.example.org/mcp", parsed.endpointUrl)
        assertEquals(McpTransport.WEBSOCKET_RELAY, parsed.transport)
        assertEquals("bearer-abc-123", parsed.bearerToken)
        assertEquals("relay-xyz-789", parsed.relayToken)
    }

    @Test
    fun `rejects malformed MCP and linkpoint pairing payloads`() {
        assertNull(PairingPayloadCodec.encodeMcp("ws://insecure.example.org/mcp", McpTransport.WEBSOCKET_RELAY))
        assertNull(PairingPayloadCodec.encodeMcp("https://192.168.1.42:8443/mcp", tlsFingerprintSha256 = "not-hex!"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pair/unknown?foo=bar"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pair/mcp?url=ftp%3A%2F%2F192.168.1.42%2Fmcp"))
    }

    @Test
    fun `round-trips routine trigger URI with strict identifier validation`() {
        val encoded = PairingPayloadCodec.encodeRoutineTrigger("photo_studio")
        assertEquals("linkpoint://routine/photo_studio", encoded)

        val parsed = PairingPayloadCodec.parse(encoded!!) as? PairingPayload.RoutineTrigger
        assertNotNull(parsed)
        assertEquals("photo_studio", parsed!!.routineId)
        assertFalse(parsed.containsSecrets)

        val customEncoded = PairingPayloadCodec.encodeRoutineTrigger("custom-1234_AB")
        assertEquals("linkpoint://routine/custom-1234_AB", customEncoded)
        assertEquals(
            PairingPayload.RoutineTrigger("custom-1234_AB"),
            PairingPayloadCodec.parse("LINKPOINT://ROUTINE/custom-1234_AB"),
        )
    }

    @Test
    fun `rejects invalid routine trigger identifiers and malformed routine URIs`() {
        assertNull(PairingPayloadCodec.encodeRoutineTrigger(""))
        assertNull(PairingPayloadCodec.encodeRoutineTrigger("   "))
        assertNull(PairingPayloadCodec.encodeRoutineTrigger("-leading-dash"))
        assertNull(PairingPayloadCodec.encodeRoutineTrigger("_leading-underscore"))
        assertNull(PairingPayloadCodec.encodeRoutineTrigger("has space"))
        assertNull(PairingPayloadCodec.encodeRoutineTrigger("../escape"))
        assertNull(PairingPayloadCodec.encodeRoutineTrigger("a/b"))
        assertNull(PairingPayloadCodec.encodeRoutineTrigger("a".repeat(65)))

        assertNull(PairingPayloadCodec.parse("linkpoint://routine/"))
        assertNull(PairingPayloadCodec.parse("linkpoint://routine/photo_studio/extra"))
        assertNull(PairingPayloadCodec.parse("linkpoint://routine/photo_studio?token=abc"))
        assertNull(PairingPayloadCodec.parse("linkpoint://routine/photo_studio#frag"))
        assertNull(PairingPayloadCodec.parse("linkpoint://routine/.."))
        assertNull(PairingPayloadCodec.parse("linkpoint://routine/photo%20studio"))
        assertNull(PairingPayloadCodec.parse("linkpoint://user@routine/photo_studio"))
        assertNull(PairingPayloadCodec.parse("linkpoint://routine:8080/photo_studio"))
    }

    @Test
    fun `round-trips resident pass, group invite, and payment request URIs`() {
        val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

        val residentUri = PairingPayloadCodec.encodeResidentPass(agentId, "Aria Vance")
        assertEquals("linkpoint://pass/resident/$agentId?name=Aria%20Vance", residentUri)
        val parsedResident = PairingPayloadCodec.parse(residentUri!!) as? PairingPayload.ResidentPass
        assertNotNull(parsedResident)
        assertFalse(parsedResident!!.containsSecrets)
        assertEquals(agentId, parsedResident.agentId)
        assertEquals("Aria Vance", parsedResident.displayName)

        val bareResidentUri = PairingPayloadCodec.encodeResidentPass(agentId)
        assertEquals("linkpoint://pass/resident/$agentId", bareResidentUri)
        assertEquals(
            PairingPayload.ResidentPass(agentId = agentId, displayName = null),
            PairingPayloadCodec.parse(bareResidentUri!!),
        )

        val groupUri = PairingPayloadCodec.encodeGroupInvite(groupId, "Builder Guild")
        assertEquals("linkpoint://pass/group/$groupId?name=Builder%20Guild", groupUri)
        val parsedGroup = PairingPayloadCodec.parse(groupUri!!) as? PairingPayload.GroupInvite
        assertNotNull(parsedGroup)
        assertFalse(parsedGroup!!.containsSecrets)
        assertEquals(groupId, parsedGroup.groupId)
        assertEquals("Builder Guild", parsedGroup.groupName)

        val payUri = PairingPayloadCodec.encodePaymentRequest(
            recipientId = agentId,
            amountLinden = 100,
            recipientName = "Aria Vance",
            memo = "Meetup coffee tip",
        )
        assertEquals(
            "linkpoint://pay/resident/$agentId?amount=100&name=Aria%20Vance&memo=Meetup%20coffee%20tip",
            payUri,
        )
        val parsedPay = PairingPayloadCodec.parse(payUri!!) as? PairingPayload.PaymentRequest
        assertNotNull(parsedPay)
        assertFalse(parsedPay!!.containsSecrets)
        assertEquals(agentId, parsedPay.recipientId)
        assertEquals("Aria Vance", parsedPay.recipientName)
        assertEquals(100, parsedPay.amountLinden)
        assertEquals("Meetup coffee tip", parsedPay.memo)
    }

    @Test
    fun `rejects null UUIDs, malformed UUIDs, invalid amounts, control chars, and unknown params`() {
        val nullUuid = UUID(0L, 0L)
        val validId = UUID.fromString("11111111-2222-3333-4444-555555555555")

        // Null UUIDs rejected on encode and parse
        assertNull(PairingPayloadCodec.encodeResidentPass(nullUuid, "Zero"))
        assertNull(PairingPayloadCodec.encodeGroupInvite(nullUuid, "Zero"))
        assertNull(PairingPayloadCodec.encodePaymentRequest(nullUuid, 50, "Zero", "Tip"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/resident/$nullUuid"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/group/$nullUuid"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$nullUuid?amount=50"))

        // Malformed UUIDs and extra path segments rejected
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/resident/not-a-uuid"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/resident/11111111-2222-3333-4444-55555555555"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/resident/$validId/extra"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/group/not-a-uuid"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/unknown/$validId"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/group/$validId?amount=10"))

        // Non-positive, non-integer, or out-of-bounds payment amounts rejected
        assertNull(PairingPayloadCodec.encodePaymentRequest(validId, 0))
        assertNull(PairingPayloadCodec.encodePaymentRequest(validId, -25))
        assertNull(PairingPayloadCodec.encodePaymentRequest(validId, PairingPayloadCodec.MAX_PAYMENT_AMOUNT_LINDEN + 1))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$validId"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$validId?amount=0"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$validId?amount=-10"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$validId?amount=12.5"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$validId?amount=010"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$validId?amount=999999999"))

        // Control characters rejected on encode and parse
        assertNull(PairingPayloadCodec.encodeResidentPass(validId, "Aria\nVance"))
        assertNull(PairingPayloadCodec.encodeGroupInvite(validId, "Guild\u0000Name"))
        assertNull(PairingPayloadCodec.encodePaymentRequest(validId, 50, "Aria", "Tip\r\nInject"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/resident/$validId?name=Aria%0AVance"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$validId?amount=50&memo=Hi%00There"))

        // Unknown / credential query parameters rejected
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/resident/$validId?token=secret"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pass/group/$validId?password=secret"))
        assertNull(PairingPayloadCodec.parse("linkpoint://pay/resident/$validId?amount=50&token=secret"))
    }

    @Test
    fun `caps display names and payment memos to safe lengths`() {
        val validId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val longName = "A".repeat(120)
        val longMemo = "M".repeat(250)

        val residentUri = PairingPayloadCodec.encodeResidentPass(validId, longName)!!
        val parsedResident = PairingPayloadCodec.parse(residentUri) as PairingPayload.ResidentPass
        assertEquals(PairingPayloadCodec.MAX_DISPLAY_NAME_LENGTH, parsedResident.displayName?.length)

        val payUri = PairingPayloadCodec.encodePaymentRequest(validId, 250, longName, longMemo)!!
        val parsedPay = PairingPayloadCodec.parse(payUri) as PairingPayload.PaymentRequest
        assertEquals(PairingPayloadCodec.MAX_DISPLAY_NAME_LENGTH, parsedPay.recipientName?.length)
        assertEquals(PairingPayloadCodec.MAX_PAYMENT_MEMO_LENGTH, parsedPay.memo?.length)

        // Parsing an externally crafted URI with overlong name/memo also caps safely
        val crafted = "linkpoint://pay/resident/$validId?amount=50&name=$longName&memo=$longMemo"
        val parsedCrafted = PairingPayloadCodec.parse(crafted) as PairingPayload.PaymentRequest
        assertEquals(PairingPayloadCodec.MAX_DISPLAY_NAME_LENGTH, parsedCrafted.recipientName?.length)
        assertEquals(PairingPayloadCodec.MAX_PAYMENT_MEMO_LENGTH, parsedCrafted.memo?.length)
    }

    @Test
    fun `round-trips LocalRegion QR payload with tlsFingerprintSha256 and stays backward compatible`() {
        val fp = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        val encodedWithTls = PairingPayloadCodec.encodeLocalRegion(
            loginUrl = "https://192.168.1.42:9000/login",
            inviteCode = "48291037",
            label = "LAN Studio",
            tlsFingerprintSha256 = fp,
        )
        assertNotNull(encodedWithTls)
        val parsedWithTls = PairingPayloadCodec.parse(encodedWithTls!!) as? PairingPayload.LocalRegion
        assertNotNull(parsedWithTls)
        assertEquals("https://192.168.1.42:9000/login", parsedWithTls!!.loginUrl)
        assertEquals("48291037", parsedWithTls.inviteCode)
        assertEquals("LAN Studio", parsedWithTls.label)
        assertEquals(fp, parsedWithTls.tlsFingerprintSha256)

        // Legacy QR payloads omitting `tls` remain valid with null tlsFingerprintSha256.
        val legacyUri = "linkpoint://pair/local-region?loginUrl=https%3A%2F%2F192.168.1.42%3A9000%2Flogin&inviteCode=48291037"
        val parsedLegacy = PairingPayloadCodec.parse(legacyUri) as? PairingPayload.LocalRegion
        assertNotNull(parsedLegacy)
        assertNull(parsedLegacy!!.tlsFingerprintSha256)

        // Malformed TLS fingerprints are rejected on both encode and parse.
        assertNull(
            PairingPayloadCodec.encodeLocalRegion(
                loginUrl = "https://192.168.1.42:9000/login",
                inviteCode = "48291037",
                tlsFingerprintSha256 = "not-valid-hex!",
            ),
        )
        assertNull(
            PairingPayloadCodec.parse("$legacyUri&tls=not-valid-hex!"),
        )
    }
}

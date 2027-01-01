package app.linkpoint.core.tools

import app.linkpoint.core.chat.LocalChatCommandParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RlvaChatFilterTest {

    private fun enabledEngine(): RlvaEngine = RlvaEngine().apply { enabled = true }

    @Test
    fun classifyCommandMapsEmoteRecvEmoteAndSendChannelExceptToChatAndIm() {
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("emote"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("recvemote"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("sendchannel_except"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("chatshout"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("chatnormal"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("chatwhisper"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("redirchat"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("rediremote"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("sendchannel"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("sendgesture"))
    }

    @Test
    fun chatShoutDowngradesToSayAndChatNormalDowngradesToWhisper() {
        val rlva = enabledEngine()
        val obj = UUID.randomUUID()
        val _ = rlva.processCommand(obj, "Gag", "@chatshout=n")

        assertFalse(rlva.canShout())
        assertTrue(rlva.canNormalChat())
        assertTrue(rlva.canWhisper())
        assertEquals(
            RlvaOutgoingChatDecision.Send("hello", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
            RlvaChatFilter.evaluateOutgoing(rlva, "hello", LocalChatCommandParser.CHAT_TYPE_SHOUT, 0),
        )

        val _ = rlva.processCommand(obj, "Gag", "@chatnormal=n")
        assertFalse(rlva.canNormalChat())
        assertEquals(
            RlvaOutgoingChatDecision.Send("hello", LocalChatCommandParser.CHAT_TYPE_WHISPER, 0),
            RlvaChatFilter.evaluateOutgoing(rlva, "hello", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
        )
        assertEquals(
            RlvaOutgoingChatDecision.Send("hello", LocalChatCommandParser.CHAT_TYPE_WHISPER, 0),
            RlvaChatFilter.evaluateOutgoing(rlva, "hello", LocalChatCommandParser.CHAT_TYPE_SHOUT, 0),
        )
    }

    @Test
    fun chatWhisperBlocksWhisperingAndCombinedRangeRestrictionsBlockAllSpeech() {
        val rlva = enabledEngine()
        val obj = UUID.randomUUID()
        val _ = rlva.processCommand(obj, "Gag", "@chatwhisper=n")

        assertFalse(rlva.canWhisper())
        assertTrue(
            RlvaChatFilter.evaluateOutgoing(rlva, "psst", LocalChatCommandParser.CHAT_TYPE_WHISPER, 0)
                is RlvaOutgoingChatDecision.Block,
        )
        assertEquals(
            RlvaOutgoingChatDecision.Send("normal", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
            RlvaChatFilter.evaluateOutgoing(rlva, "normal", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
        )

        val _ = rlva.processCommand(obj, "Gag", "@chatnormal=n,chatshout=n")
        assertTrue(
            RlvaChatFilter.evaluateOutgoing(rlva, "hello", LocalChatCommandParser.CHAT_TYPE_SAY, 0)
                is RlvaOutgoingChatDecision.Block,
        )
        assertTrue(
            RlvaChatFilter.evaluateOutgoing(rlva, "HEY", LocalChatCommandParser.CHAT_TYPE_SHOUT, 0)
                is RlvaOutgoingChatDecision.Block,
        )
    }

    @Test
    fun redirChatAndRedirEmoteRedirectToMultiplePositiveChannels() {
        val rlva = enabledEngine()
        val obj1 = UUID.randomUUID()
        val obj2 = UUID.randomUUID()
        val _ = rlva.processCommand(obj1, "GagA", "@sendchat=n,redirchat:42=n,redirchat:0=n,redirchat:-7=n")
        val _ = rlva.processCommand(obj2, "GagB", "@redirchat:99=n,rediremote:77=n")

        assertEquals(setOf(42, 99), rlva.redirectChatChannels())
        assertEquals(setOf(77), rlva.redirectEmoteChannels())

        assertEquals(
            RlvaOutgoingChatDecision.Redirect("muffled", LocalChatCommandParser.CHAT_TYPE_SAY, setOf(42, 99)),
            RlvaChatFilter.evaluateOutgoing(rlva, "muffled", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
        )
        assertEquals(
            RlvaOutgoingChatDecision.Redirect("/me waves", LocalChatCommandParser.CHAT_TYPE_SAY, setOf(77)),
            RlvaChatFilter.evaluateOutgoing(rlva, "/me waves", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
        )
    }

    @Test
    fun sendChannelGatesNonZeroChannelsAndHonorsPerChannelExceptions() {
        val rlva = enabledEngine()
        val obj = UUID.randomUUID()
        val _ = rlva.processCommand(obj, "Relay", "@sendchannel=n,sendchannel:55=add,sendchannel_except:88=n")

        assertFalse(rlva.canSendChannel(12))
        assertTrue(rlva.canSendChannel(55))
        assertTrue(rlva.canSendChannel(88))
        assertTrue(rlva.canSendChannel(0))
        assertFalse(rlva.canSendChat(12))
        assertTrue(rlva.canSendChat(55))

        assertTrue(
            RlvaChatFilter.evaluateOutgoing(rlva, "cmd", LocalChatCommandParser.CHAT_TYPE_SAY, 12)
                is RlvaOutgoingChatDecision.Block,
        )
        assertEquals(
            RlvaOutgoingChatDecision.Send("cmd", LocalChatCommandParser.CHAT_TYPE_SAY, 55),
            RlvaChatFilter.evaluateOutgoing(rlva, "cmd", LocalChatCommandParser.CHAT_TYPE_SAY, 55),
        )
        assertEquals(
            RlvaOutgoingChatDecision.Send("cmd", LocalChatCommandParser.CHAT_TYPE_SAY, 88),
            RlvaChatFilter.evaluateOutgoing(rlva, "cmd", LocalChatCommandParser.CHAT_TYPE_SAY, 88),
        )
    }

    @Test
    fun emoteAllowedUnderSendChatRestrictionUnlessEmoteAlsoRestricted() {
        val rlva = enabledEngine()
        val obj = UUID.randomUUID()
        val _ = rlva.processCommand(obj, "Gag", "@sendchat=n")

        assertTrue(RlvaChatFilter.isEmote("/me waves"))
        assertTrue(RlvaChatFilter.isEmote("/ME's hat tips"))
        assertFalse(RlvaChatFilter.isEmote("/meter reading"))

        assertTrue(
            RlvaChatFilter.evaluateOutgoing(rlva, "hello", LocalChatCommandParser.CHAT_TYPE_SAY, 0)
                is RlvaOutgoingChatDecision.Block,
        )
        assertEquals(
            RlvaOutgoingChatDecision.Send("/me nods", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
            RlvaChatFilter.evaluateOutgoing(rlva, "/me nods", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
        )

        val _ = rlva.processCommand(obj, "Gag", "@emote=n")
        assertFalse(rlva.canEmote())
        assertTrue(
            RlvaChatFilter.evaluateOutgoing(rlva, "/me nods", LocalChatCommandParser.CHAT_TYPE_SAY, 0)
                is RlvaOutgoingChatDecision.Block,
        )
    }

    @Test
    fun incomingChatHonorsRecvChatExceptionsRecvEmoteAndSystemObjectExemptions() {
        val rlva = enabledEngine()
        val obj = UUID.randomUUID()
        val allowedSender = UUID.randomUUID()
        val blockedSender = UUID.randomUUID()
        val _ = rlva.processCommand(obj, "Hood", "@recvchat=n,recvchat:$allowedSender=add")

        assertFalse(rlva.canReceiveChat())
        assertTrue(rlva.canReceiveChat(allowedSender))
        assertFalse(rlva.canReceiveChat(blockedSender))
        assertTrue(rlva.canReceiveEmote(blockedSender))

        assertEquals(
            RlvaIncomingChatDecision.ALLOW,
            RlvaChatFilter.evaluateIncoming(rlva, sourceType = 1, senderId = allowedSender, message = "hi"),
        )
        assertEquals(
            RlvaIncomingChatDecision.DROP,
            RlvaChatFilter.evaluateIncoming(rlva, sourceType = 1, senderId = blockedSender, message = "hi"),
        )
        assertEquals(
            RlvaIncomingChatDecision.ALLOW,
            RlvaChatFilter.evaluateIncoming(rlva, sourceType = 1, senderId = blockedSender, message = "/me waves"),
        )

        val _ = rlva.processCommand(obj, "Hood", "@recvemote=n,recvemote:$allowedSender=add")
        assertEquals(
            RlvaIncomingChatDecision.ALLOW,
            RlvaChatFilter.evaluateIncoming(rlva, sourceType = 1, senderId = allowedSender, message = "/me waves"),
        )
        assertEquals(
            RlvaIncomingChatDecision.DROP,
            RlvaChatFilter.evaluateIncoming(rlva, sourceType = 1, senderId = blockedSender, message = "/me waves"),
        )

        // System alerts (sourceType 0) and object messages (sourceType 2) are never blocked.
        assertEquals(
            RlvaIncomingChatDecision.ALLOW,
            RlvaChatFilter.evaluateIncoming(rlva, sourceType = 0, senderId = blockedSender, message = "Region restarting"),
        )
        assertEquals(
            RlvaIncomingChatDecision.ALLOW,
            RlvaChatFilter.evaluateIncoming(rlva, sourceType = 2, senderId = blockedSender, message = "/me hums"),
        )
    }

    @Test
    fun showNametagsSeparates3dNametagsFromGlobalShowNames() {
        val rlva = enabledEngine()
        val obj = UUID.randomUUID()

        assertTrue(rlva.canShowNames())
        assertTrue(rlva.canShowNametags())

        val _ = rlva.processCommand(obj, "Blindfold", "@shownametags=n")
        assertTrue("canShowNames() must stay true under @shownametags=n alone", rlva.canShowNames())
        assertFalse("canShowNametags() must be false under @shownametags=n", rlva.canShowNametags())

        val _ = rlva.processCommand(obj, "Blindfold", "@shownametags=y,shownames=n")
        assertFalse("canShowNames() must be false under @shownames=n", rlva.canShowNames())
        assertFalse("canShowNametags() must also be false under @shownames=n", rlva.canShowNametags())

        val _ = rlva.processCommand(obj, "Blindfold", "@shownames=y")
        assertTrue(rlva.canShowNames())
        assertTrue(rlva.canShowNametags())
    }

    @Test
    fun incomingLocalChatAlwaysExemptsLindenLabStaff() {
        val rlva = enabledEngine()
        val obj = UUID.randomUUID()
        val lindenId = UUID.randomUUID()
        val residentId = UUID.randomUUID()

        val _ = rlva.processCommand(
            obj,
            "Collar",
            "@recvchat=n,recvchat_sec=n,recvchatfrom:$lindenId=n,recvemote=n,recvemote_sec=n,recvemotefrom:$lindenId=n",
        )

        assertEquals(
            RlvaIncomingChatDecision.ALLOW,
            RlvaChatFilter.evaluateIncoming(
                rlva = rlva,
                sourceType = 1,
                senderId = lindenId,
                message = "Official announcement",
                fromName = "Governor Linden",
            ),
        )
        assertEquals(
            RlvaIncomingChatDecision.ALLOW,
            RlvaChatFilter.evaluateIncoming(
                rlva = rlva,
                sourceType = 1,
                senderId = lindenId,
                message = "/me waves officially",
                fromName = "Support Linden",
            ),
        )
        assertEquals(
            RlvaIncomingChatDecision.DROP,
            RlvaChatFilter.evaluateIncoming(
                rlva = rlva,
                sourceType = 1,
                senderId = residentId,
                message = "hello",
                fromName = "Regular Resident",
            ),
        )
        assertEquals(
            RlvaIncomingChatDecision.DROP,
            RlvaChatFilter.evaluateIncoming(
                rlva = rlva,
                sourceType = 1,
                senderId = residentId,
                message = "/me waves",
                fromName = "Regular Resident",
            ),
        )
    }

    @Test
    fun showNamesAndShowNametagsHonorPerAvatarExceptionsAndSecureGates() {
        val rlva = enabledEngine()
        val collar = UUID.randomUUID()
        val trustedPartner = UUID.randomUUID()
        val stranger = UUID.randomUUID()

        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("shownames_sec"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("shownametags_sec"))

        // Plain @shownames=n with per-UUID exception reveals trustedPartner in both names and nametags.
        val _ = rlva.processCommand(collar, "Collar", "@shownames=n,shownames:$trustedPartner=add")
        assertFalse(rlva.canShowNames())
        assertFalse(rlva.canShowNametags())
        assertTrue(rlva.canShowNames(trustedPartner))
        assertTrue(rlva.canShowNametags(trustedPartner))
        assertFalse(rlva.canShowNames(stranger))
        assertFalse(rlva.canShowNametags(stranger))
        assertTrue(rlva.hasNametagExceptions())

        // @shownametags_sec=n alone hides nametags for strangers but keeps canShowNames() open.
        val _ = rlva.processCommand(collar, "Collar", "@clear,shownametags_sec=n,shownametags:$trustedPartner=add")
        assertTrue(rlva.canShowNames())
        assertTrue(rlva.canShowNames(stranger))
        assertFalse(rlva.canShowNametags())
        assertTrue(rlva.canShowNametags(trustedPartner))
        assertFalse(rlva.canShowNametags(stranger))

        // @shownames:<uuid>=add also exempts both @shownames_sec=n and @shownametags_sec=n on the same object.
        val _ = rlva.processCommand(collar, "Collar", "@clear,shownames_sec=n,shownametags_sec=n,shownames:$trustedPartner=add")
        assertTrue(rlva.canShowNames(trustedPartner))
        assertTrue(rlva.canShowNametags(trustedPartner))
        assertFalse(rlva.canShowNames(stranger))
        assertFalse(rlva.canShowNametags(stranger))
    }
}

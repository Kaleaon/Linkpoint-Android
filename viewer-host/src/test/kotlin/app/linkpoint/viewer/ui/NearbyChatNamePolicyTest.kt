package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class NearbyChatNamePolicyTest {

    private val self = UUID(1, 1)
    private val other = UUID(2, 2)
    private val fallback = "Resident"

    private fun display(
        name: String?,
        senderId: UUID? = other,
        isObject: Boolean = false,
        canShowNames: Boolean,
    ): String = NearbyChatNamePolicy.displaySender(
        name = name,
        senderId = senderId,
        selfId = self,
        isObject = isObject,
        canShowNames = canShowNames,
        localizedFallback = fallback,
    )

    @Test
    fun otherResidentShownWhenGateOpenAndFallbackWhenHidden() {
        assertEquals("Ada Lovelace", display("Ada Lovelace", canShowNames = true))
        assertEquals(fallback, display("Ada Lovelace", canShowNames = false))
    }

    @Test
    fun selfAndObjectAreExemptWhileHidden() {
        assertEquals("Me Myself", display("Me Myself", senderId = self, canShowNames = false))
        assertEquals("Vendor Box", display("Vendor Box", isObject = true, canShowNames = false))
    }

    @Test
    fun blankAndNullNamesUseFallback() {
        assertEquals(fallback, display(null, canShowNames = true))
        assertEquals(fallback, display("   ", canShowNames = false))
    }

    @Test
    fun localizedFallbackIsHonoured() {
        assertEquals(
            "Residente",
            NearbyChatNamePolicy.displaySender(
                name = "Ada Lovelace",
                senderId = other,
                selfId = self,
                isObject = false,
                canShowNames = false,
                localizedFallback = "Residente",
            ),
        )
    }

    @Test
    fun inlineLinkSenderIsNullWhileHiddenForOtherResidents() {
        assertNull(
            NearbyChatNamePolicy.inlineLinkSender("Ada Lovelace", other, self, false, false),
        )
        assertEquals(
            "Ada Lovelace",
            NearbyChatNamePolicy.inlineLinkSender("Ada Lovelace", other, self, false, true),
        )
        assertEquals(
            "Me Myself",
            NearbyChatNamePolicy.inlineLinkSender("Me Myself", self, self, false, false),
        )
        assertEquals(
            "Vendor Box",
            NearbyChatNamePolicy.inlineLinkSender("Vendor Box", other, self, true, false),
        )
        assertNull(NearbyChatNamePolicy.inlineLinkSender("  ", other, self, false, true))
    }

    @Test
    fun mentionCandidatesSuppressedWhileHidden() {
        val candidates = listOf("Ada Lovelace", "Grace Hopper")
        assertEquals(candidates, NearbyChatNamePolicy.mentionCandidates(candidates, true))
        assertEquals(emptyList<String>(), NearbyChatNamePolicy.mentionCandidates(candidates, false))
    }

    @Test
    fun displayChatEntrySenderRedactsOtherResidentsAndExemptsSelfObjectAndSystem() {
        val otherEntry = app.linkpoint.core.model.ChatEntry(
            id = 1L,
            kind = app.linkpoint.core.model.ChatKind.LOCAL,
            fromId = other,
            fromName = "Ada Lovelace",
            text = "Hello there",
            timestampMs = 1L,
        )
        assertEquals(
            fallback,
            NearbyChatNamePolicy.displayChatEntrySender(
                entry = otherEntry,
                selfId = self,
                canShowNames = false,
                localizedFallback = fallback,
            ),
        )
        assertEquals(
            "Ada Lovelace",
            NearbyChatNamePolicy.displayChatEntrySender(
                entry = otherEntry,
                selfId = self,
                canShowNames = true,
                localizedFallback = fallback,
            ),
        )

        val selfEntry = otherEntry.copy(id = 2L, fromId = self, fromName = "Me Myself", outgoing = true)
        assertEquals(
            "Me Myself",
            NearbyChatNamePolicy.displayChatEntrySender(
                entry = selfEntry,
                selfId = self,
                canShowNames = false,
                localizedFallback = fallback,
            ),
        )

        val objectEntry = otherEntry.copy(id = 3L, kind = app.linkpoint.core.model.ChatKind.OBJECT_IM, fromName = "Vendor Box")
        assertEquals(
            "Vendor Box",
            NearbyChatNamePolicy.displayChatEntrySender(
                entry = objectEntry,
                selfId = self,
                canShowNames = false,
                localizedFallback = fallback,
            ),
        )

        val systemEntry = otherEntry.copy(id = 4L, kind = app.linkpoint.core.model.ChatKind.SYSTEM, fromName = "System")
        assertEquals(
            "System",
            NearbyChatNamePolicy.displayChatEntrySender(
                entry = systemEntry,
                selfId = self,
                canShowNames = false,
                localizedFallback = fallback,
            ),
        )
    }

    @Test
    fun agentUriNameResolverReturnsNullWhenNamesHidden() {
        val resolver = NearbyChatNamePolicy.agentUriNameResolver(canShowNames = false) { "Ada Lovelace" }
        assertNull(resolver)

        val openResolver = NearbyChatNamePolicy.agentUriNameResolver(canShowNames = true) { "Ada Lovelace" }
        assertEquals("Ada Lovelace", openResolver?.invoke(other))
    }
}

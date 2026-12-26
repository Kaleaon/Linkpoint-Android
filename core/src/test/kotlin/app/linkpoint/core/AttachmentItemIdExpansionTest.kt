package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class AttachmentItemIdExpansionTest {
    private fun id(n: Long): UUID = UUID(0L, n)

    @Test
    fun emptyInputStaysEmpty() {
        val result = expandAttachmentItemIdsWithCofLinks(emptySet(), listOf(id(1) to id(2)))
        assertEquals(emptySet<UUID>(), result)
    }

    @Test
    fun noCofLinksPassesInputThroughInOrder() {
        val input = linkedSetOf(id(3), id(1))
        val result = expandAttachmentItemIdsWithCofLinks(input, emptyList())
        assertEquals(listOf(id(3), id(1)), result.toList())
    }

    @Test
    fun linkEntryInSetAddsItsTarget() {
        val result = expandAttachmentItemIdsWithCofLinks(setOf(id(1)), listOf(id(1) to id(2)))
        assertEquals(setOf(id(1), id(2)), result)
    }

    @Test
    fun linkTargetInSetAddsTheLinkEntry() {
        val result = expandAttachmentItemIdsWithCofLinks(setOf(id(2)), listOf(id(1) to id(2)))
        assertEquals(setOf(id(2), id(1)), result)
    }

    @Test
    fun nonLinkEntriesNeverExpand() {
        val links = listOf(id(1) to null, id(3) to null)
        val result = expandAttachmentItemIdsWithCofLinks(setOf(id(1), id(2)), links)
        assertEquals(setOf(id(1), id(2)), result)
    }

    @Test
    fun unrelatedLinksAreIgnoredAndMatchesDedupe() {
        val links = listOf(id(1) to id(2), id(1) to id(2), id(8) to id(9))
        val result = expandAttachmentItemIdsWithCofLinks(setOf(id(1), id(2)), links)
        assertEquals(setOf(id(1), id(2)), result)
    }
}

package app.linkpoint.core

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LiveChatIdOrderingTest {
    @Test
    fun concurrentLiveAppendsAllocateIdsInPublishedOrder() = runTest {
        val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
        val session = createTestViewerSession(http = noHttp, scope = backgroundScope)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val barrier = CyclicBarrier(2)
            val futures = List(2) { worker ->
                executor.submit<List<Long>> {
                    barrier.await(5, TimeUnit.SECONDS)
                    List(32) { index ->
                        session.appendLiveChat(trackUnread = false) { id ->
                            assertTrue(Thread.holdsLock(session.chatBudgetLock))
                            ChatEntry(
                                id = id,
                                kind = ChatKind.SYSTEM,
                                fromId = null,
                                fromName = "System",
                                text = "$worker-$index",
                                timestampMs = index.toLong(),
                            )
                        }
                    }
                }
            }
            val assignedIds = futures.flatMap { it.get(5, TimeUnit.SECONDS) }
            val entries = session.chat.value
            assertEquals(64, entries.size)
            assertEquals(assignedIds.sorted(), entries.map { it.id })
            assertTrue(entries.zipWithNext().all { (first, second) -> first.id < second.id })
            assertEquals(0, session.chatUnreadState.value.totalCount)
        } finally {
            executor.shutdownNow()
        }
    }
}

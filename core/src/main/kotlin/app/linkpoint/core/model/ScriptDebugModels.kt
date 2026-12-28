package app.linkpoint.core.model

import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Classification for entries captured in the unified Script & LSL Console. */
enum class ScriptDebugMessageKind {
    DEBUG_ERROR,
    OWNER_SAY,
    OBJECT_CHAT,
    OUTBOUND_COMMAND,
}

/** Single LSL console entry: `DEBUG_CHANNEL` error, `llOwnerSay`, object chat, or outbound LSL channel command. */
data class ScriptDebugEntry(
    val id: Long,
    val objectId: UUID,
    val objectName: String,
    val ownerId: UUID?,
    val position: Vec3,
    val message: String,
    val timestampMs: Long,
    val kind: ScriptDebugMessageKind = ScriptDebugMessageKind.DEBUG_ERROR,
    val channel: Int? = null,
    val chatType: Int = ChatType.DEBUG_MSG,
)

/** Per-object grouping of script console messages for tabbed inspection and world error markers. */
data class ScriptDebugObjectGroup(
    val objectId: UUID,
    val objectName: String,
    val ownerId: UUID?,
    val position: Vec3,
    val entries: List<ScriptDebugEntry>,
    val unreadCount: Int,
    val lastTimestampMs: Long,
) {
    /** Number of `DEBUG_CHANNEL` error entries in this object group (used for 3D warning badges). */
    val errorCount: Int
        get() = entries.count { it.kind == ScriptDebugMessageKind.DEBUG_ERROR }
}

/** Immutable snapshot of session-scoped script console messages and per-channel command history exposed by [app.linkpoint.core.ViewerSession]. */
data class ScriptDebugState(
    val entries: List<ScriptDebugEntry> = emptyList(),
    val groups: List<ScriptDebugObjectGroup> = emptyList(),
    val unreadCount: Int = 0,
    val commandHistoryByChannel: Map<Int, List<String>> = emptyMap(),
) {
    /** Returns entries filtered by optional source [objectId] and optional [kind]. */
    fun entriesFor(
        objectId: UUID? = null,
        kind: ScriptDebugMessageKind? = null,
    ): List<ScriptDebugEntry> {
        val base = when {
            kind == ScriptDebugMessageKind.OUTBOUND_COMMAND -> entries
            objectId == null -> entries
            else -> groups.firstOrNull { it.objectId == objectId }?.entries ?: emptyList()
        }
        return if (kind == null) base else base.filter { it.kind == kind }
    }

    /** Returns recorded command history for [channel], oldest to newest. */
    fun historyForChannel(channel: Int): List<String> = commandHistoryByChannel[channel].orEmpty()
}

/**
 * Thread-safe, bounded session store for unified LSL console entries (`DEBUG_CHANNEL`,
 * `llOwnerSay`, object chat, and outbound LSL channel commands) plus bounded per-channel
 * command history.
 *
 * Caps retained messages per source object ([maxPerObject]) and across the whole session
 * ([maxTotal]) so runaway LSL loops or chatty HUDs cannot exhaust device memory.
 */
class ScriptDebugStore(
    private val maxPerObject: Int = DEFAULT_MAX_PER_OBJECT,
    private val maxTotal: Int = DEFAULT_MAX_TOTAL,
    private val maxHistoryPerChannel: Int = DEFAULT_MAX_HISTORY_PER_CHANNEL,
    private val maxHistoryChannels: Int = DEFAULT_MAX_HISTORY_CHANNELS,
) {
    private val lock = Any()
    private val allEntries = ArrayDeque<ScriptDebugEntry>()
    private val entriesByObject = LinkedHashMap<UUID, ArrayDeque<ScriptDebugEntry>>()
    private val unreadByObject = HashMap<UUID, Int>()
    private val historyByChannel = LinkedHashMap<Int, ArrayDeque<String>>()

    fun record(entry: ScriptDebugEntry): ScriptDebugState = synchronized(lock) {
        recordEntryLocked(entry)
        buildSnapshotLocked()
    }

    /**
     * Records an outbound LSL channel command into both the transcript (as
     * [ScriptDebugMessageKind.OUTBOUND_COMMAND]) and bounded per-channel history.
     */
    fun recordCommand(
        id: Long,
        channel: Int,
        message: String,
        chatType: Int = ChatType.NORMAL,
        timestampMs: Long,
        senderName: String = "You",
    ): ScriptDebugState = synchronized(lock) {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return@synchronized buildSnapshotLocked()
        val entry = ScriptDebugEntry(
            id = id,
            objectId = OUTBOUND_COMMAND_OBJECT_ID,
            objectName = senderName,
            ownerId = null,
            position = Vec3.ZERO,
            message = trimmed,
            timestampMs = timestampMs,
            kind = ScriptDebugMessageKind.OUTBOUND_COMMAND,
            channel = channel,
            chatType = chatType,
        )
        recordEntryLocked(entry)
        recordHistoryLocked(channel, trimmed)
        buildSnapshotLocked()
    }

    fun historyForChannel(channel: Int): List<String> = synchronized(lock) {
        historyByChannel[channel]?.toList().orEmpty()
    }

    fun markRead(objectId: UUID? = null): ScriptDebugState = synchronized(lock) {
        if (objectId == null) {
            unreadByObject.clear()
        } else {
            unreadByObject.remove(objectId)
        }
        buildSnapshotLocked()
    }

    fun clearObject(objectId: UUID): ScriptDebugState = synchronized(lock) {
        if (entriesByObject.remove(objectId) != null) {
            unreadByObject.remove(objectId)
            allEntries.removeAll { it.objectId == objectId }
        }
        buildSnapshotLocked()
    }

    fun clearAll(clearHistory: Boolean = false): ScriptDebugState = synchronized(lock) {
        allEntries.clear()
        entriesByObject.clear()
        unreadByObject.clear()
        if (clearHistory) {
            historyByChannel.clear()
        }
        buildSnapshotLocked()
    }

    fun purgeMuted(isMuted: (objectId: UUID, objectName: String, ownerId: UUID?) -> Boolean): ScriptDebugState = synchronized(lock) {
        val removedIds = HashSet<UUID>()
        for ((objectId, queue) in entriesByObject) {
            val latest = queue.lastOrNull() ?: continue
            if (isMuted(objectId, latest.objectName, latest.ownerId)) {
                removedIds += objectId
            }
        }
        if (removedIds.isNotEmpty()) {
            for (id in removedIds) {
                entriesByObject.remove(id)
                unreadByObject.remove(id)
            }
            allEntries.removeAll { it.objectId in removedIds }
        }
        buildSnapshotLocked()
    }

    fun snapshot(): ScriptDebugState = synchronized(lock) {
        buildSnapshotLocked()
    }

    private fun recordEntryLocked(entry: ScriptDebugEntry) {
        allEntries.addLast(entry)
        if (entry.kind != ScriptDebugMessageKind.OUTBOUND_COMMAND) {
            val objectQueue = entriesByObject.getOrPut(entry.objectId) { ArrayDeque() }
            objectQueue.addLast(entry)
            if (entry.kind == ScriptDebugMessageKind.DEBUG_ERROR) {
                val currentUnread = unreadByObject[entry.objectId] ?: 0
                unreadByObject[entry.objectId] = (currentUnread + 1).coerceAtMost(maxPerObject)
            }
            while (objectQueue.size > maxPerObject) {
                val evicted = objectQueue.removeFirst()
                removeFromAllEntries(evicted.id)
                reconcileUnreadLocked(entry.objectId, objectQueue)
            }
        }
        while (allEntries.size > maxTotal) {
            val evicted = allEntries.removeFirst()
            if (evicted.kind != ScriptDebugMessageKind.OUTBOUND_COMMAND) {
                val q = entriesByObject[evicted.objectId]
                if (q != null) {
                    if (q.firstOrNull()?.id == evicted.id) {
                        q.removeFirst()
                    } else {
                        q.removeAll { it.id == evicted.id }
                    }
                    if (q.isEmpty()) {
                        entriesByObject.remove(evicted.objectId)
                        unreadByObject.remove(evicted.objectId)
                    } else {
                        reconcileUnreadLocked(evicted.objectId, q)
                    }
                }
            }
        }
    }

    private fun reconcileUnreadLocked(objectId: UUID, queue: ArrayDeque<ScriptDebugEntry>) {
        val unread = unreadByObject[objectId] ?: return
        val maxErrorUnread = queue.count { it.kind == ScriptDebugMessageKind.DEBUG_ERROR }
        if (unread > maxErrorUnread) {
            if (maxErrorUnread == 0) {
                unreadByObject.remove(objectId)
            } else {
                unreadByObject[objectId] = maxErrorUnread
            }
        }
    }

    private fun recordHistoryLocked(channel: Int, command: String) {
        val existing = historyByChannel.remove(channel) ?: ArrayDeque()
        if (existing.lastOrNull() != command) {
            existing.addLast(command)
            while (existing.size > maxHistoryPerChannel) {
                existing.removeFirst()
            }
        }
        historyByChannel[channel] = existing
        while (historyByChannel.size > maxHistoryChannels) {
            val oldestKey = historyByChannel.entries.firstOrNull()?.key ?: break
            historyByChannel.remove(oldestKey)
        }
    }

    private fun removeFromAllEntries(entryId: Long) {
        val idx = allEntries.indexOfFirst { it.id == entryId }
        if (idx >= 0) {
            allEntries.removeAt(idx)
        }
    }

    private fun buildSnapshotLocked(): ScriptDebugState {
        val historySnapshot = if (historyByChannel.isEmpty()) {
            emptyMap()
        } else {
            historyByChannel.entries.associate { (ch, queue) -> ch to queue.toList() }
        }
        if (allEntries.isEmpty()) {
            return ScriptDebugState(commandHistoryByChannel = historySnapshot)
        }
        val groups = entriesByObject.entries
            .mapNotNull { (objectId, queue) ->
                val list = queue.toList()
                val latest = list.lastOrNull() ?: return@mapNotNull null
                val maxErrorUnread = list.count { it.kind == ScriptDebugMessageKind.DEBUG_ERROR }
                val unread = (unreadByObject[objectId] ?: 0).coerceIn(0, maxErrorUnread)
                ScriptDebugObjectGroup(
                    objectId = objectId,
                    objectName = latest.objectName,
                    ownerId = latest.ownerId,
                    position = latest.position,
                    entries = list,
                    unreadCount = unread,
                    lastTimestampMs = latest.timestampMs,
                )
            }
            .sortedByDescending { it.lastTimestampMs }
        val totalUnread = groups.sumOf { it.unreadCount }
        return ScriptDebugState(
            entries = allEntries.toList(),
            groups = groups,
            unreadCount = totalUnread,
            commandHistoryByChannel = historySnapshot,
        )
    }

    companion object {
        const val DEFAULT_MAX_PER_OBJECT: Int = 200
        const val DEFAULT_MAX_TOTAL: Int = 500
        const val DEFAULT_MAX_HISTORY_PER_CHANNEL: Int = 50
        const val DEFAULT_MAX_HISTORY_CHANNELS: Int = 32
        val OUTBOUND_COMMAND_OBJECT_ID: UUID = UUID(0L, 0L)
    }
}

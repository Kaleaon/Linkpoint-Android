package app.linkpoint.viewer.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A single persisted local chat, direct IM, or group chat transcript line. */
data class ChatLogRecord(
    val timestampMs: Long,
    val channelKey: String,
    val channelLabel: String,
    val senderName: String,
    val message: String,
    val outgoing: Boolean,
)

/**
 * Zero-permission, app-private per-account chat & IM transcript store (`filesDir/chat_logs/`).
 * Stores UTF-8 tab-delimited lines so transcripts stay fast to append, search, filter, and export
 * via Android Share / SAF `CreateDocument` without requesting device storage permissions.
 */
class ChatLogStore(
    private val rootDir: File,
) {
    private val lock = Any()

    fun append(accountKey: String, record: ChatLogRecord) {
        val cleanMsg = record.message.trim()
        if (cleanMsg.isEmpty()) return
        synchronized(lock) {
            val file = fileForAccount(accountKey)
            file.parentFile?.mkdirs()
            val line = encodeRecord(record.copy(message = cleanMsg))
            file.appendText("$line\n", Charsets.UTF_8)
            trimIfOversized(file)
        }
    }

    fun loadAll(accountKey: String): List<ChatLogRecord> = synchronized(lock) {
        val file = fileForAccount(accountKey)
        if (!file.exists()) return emptyList()
        runCatching {
            file.useLines(Charsets.UTF_8) { seq ->
                seq.mapNotNull { decodeRecord(it) }.toList()
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Reads the active account's transcript log and returns bounded recent records grouped by
     * `channelKey`, preserving chronological order within each channel.
     *
     * Retains at most [maxPerChannel] recent lines per channel and at most [maxThreads] most
     * recently active non-local conversation threads (plus [CHANNEL_LOCAL] when present).
     */
    fun loadRecentByChannel(
        accountKey: String,
        maxPerChannel: Int = DEFAULT_HYDRATION_MAX_PER_CHANNEL,
        maxThreads: Int = DEFAULT_HYDRATION_MAX_THREADS,
    ): Map<String, List<ChatLogRecord>> {
        if (maxPerChannel <= 0 || maxThreads <= 0) return emptyMap()
        val all = loadAll(accountKey)
        if (all.isEmpty()) return emptyMap()

        val perChannel = LinkedHashMap<String, ArrayDeque<ChatLogRecord>>()
        val lastTimestamp = HashMap<String, Long>()
        for (record in all) {
            val key = record.channelKey
            if (key.isBlank()) continue
            val deque = perChannel.getOrPut(key) { ArrayDeque(minOf(maxPerChannel, 16)) }
            if (deque.size >= maxPerChannel) {
                deque.removeFirst()
            }
            deque.addLast(record)
            val prevTs = lastTimestamp[key] ?: Long.MIN_VALUE
            if (record.timestampMs >= prevTs) {
                lastTimestamp[key] = record.timestampMs
            }
        }

        val result = LinkedHashMap<String, List<ChatLogRecord>>()
        perChannel[CHANNEL_LOCAL]?.let { localRecords ->
            if (localRecords.isNotEmpty()) {
                result[CHANNEL_LOCAL] = localRecords.toList()
            }
        }

        val recentThreadKeys = perChannel.keys
            .asSequence()
            .filter { it != CHANNEL_LOCAL }
            .sortedByDescending { lastTimestamp[it] ?: Long.MIN_VALUE }
            .take(maxThreads)

        for (key in recentThreadKeys) {
            val records = perChannel[key] ?: continue
            if (records.isNotEmpty()) {
                result[key] = records.toList()
            }
        }
        return result
    }

    fun clear(accountKey: String) = synchronized(lock) {
        val file = fileForAccount(accountKey)
        if (file.exists()) {
            file.delete()
        }
    }

    private fun fileForAccount(accountKey: String): File {
        val safe = sanitizeKey(accountKey)
        return File(File(rootDir, safe), "transcript.log")
    }

    private fun trimIfOversized(file: File) {
        if (file.length() <= MAX_LOG_BYTES) return
        val parent = file.parentFile ?: return
        val tmpFile = File(parent, "${file.name}.tmp")
        try {
            var retainedSlice: ByteArray? = null
            var retainedOffset = 0
            var retainedLength = 0
            var oversizedLineStart = -1L
            var fileLength = 0L

            RandomAccessFile(file, "r").use { raf ->
                fileLength = raf.length()
                if (fileLength <= MAX_LOG_BYTES) return

                val readSize = minOf(fileLength, TRIM_TARGET_BYTES + 1L).toInt()
                val readStart = fileLength - readSize
                val buf = ByteArray(readSize)
                raf.seek(readStart)
                raf.readFully(buf)

                if (buf.isEmpty()) return
                val hasTrailingNewline = buf[buf.lastIndex] == NEWLINE_BYTE
                val scanStart = if (hasTrailingNewline) buf.lastIndex - 1 else buf.lastIndex
                var linesFound = 0
                var keepStart = -1
                for (i in scanStart downTo 0) {
                    if (buf[i] == NEWLINE_BYTE) {
                        linesFound++
                        keepStart = i + 1
                        if (linesFound >= MAX_RETAINED_LINES) break
                    }
                }
                if (readStart == 0L && linesFound < MAX_RETAINED_LINES && buf.size <= TRIM_TARGET_BYTES) {
                    keepStart = 0
                }

                if (keepStart >= 0) {
                    retainedSlice = buf
                    retainedOffset = keepStart
                    retainedLength = buf.size - keepStart
                } else {
                    oversizedLineStart = findPreviousNewlineEnd(raf, readStart)
                }
            }

            if (retainedSlice != null) {
                FileOutputStream(tmpFile, false).use { out ->
                    out.write(retainedSlice, retainedOffset, retainedLength)
                }
            } else if (oversizedLineStart >= 0L) {
                RandomAccessFile(file, "r").use { raf ->
                    raf.seek(oversizedLineStart)
                    FileOutputStream(tmpFile, false).use { out ->
                        val chunk = ByteArray(STREAM_BUFFER_BYTES)
                        var remaining = fileLength - oversizedLineStart
                        while (remaining > 0L) {
                            val toRead = minOf(remaining, chunk.size.toLong()).toInt()
                            val n = raf.read(chunk, 0, toRead)
                            if (n <= 0) break
                            out.write(chunk, 0, n)
                            remaining -= n
                        }
                    }
                }
            } else {
                return
            }

            replaceFileAtomically(tmpFile, file)
        } catch (_: IOException) {
            // Best-effort trim; keep existing log intact if an I/O error occurs.
        } finally {
            if (tmpFile.exists()) {
                val _ = tmpFile.delete()
            }
        }
    }

    private fun findPreviousNewlineEnd(raf: RandomAccessFile, beforeOffset: Long): Long {
        val chunk = ByteArray(STREAM_BUFFER_BYTES)
        var pos = beforeOffset
        while (pos > 0L) {
            val toRead = minOf(pos, chunk.size.toLong()).toInt()
            pos -= toRead
            raf.seek(pos)
            raf.readFully(chunk, 0, toRead)
            for (i in toRead - 1 downTo 0) {
                if (chunk[i] == NEWLINE_BYTE) {
                    return pos + i + 1L
                }
            }
        }
        return 0L
    }

    private fun replaceFileAtomically(source: File, target: File) {
        try {
            val _ = Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: IOException) {
            if (!source.renameTo(target)) {
                source.inputStream().use { input ->
                    FileOutputStream(target, false).use { output ->
                        val _ = input.copyTo(output)
                    }
                }
                val _ = source.delete()
            }
        }
    }

    companion object {
        const val CHANNEL_ALL = "all"
        const val CHANNEL_LOCAL = "local"
        const val DEFAULT_HYDRATION_MAX_PER_CHANNEL = 50
        const val DEFAULT_HYDRATION_MAX_THREADS = 20
        internal const val MAX_LOG_BYTES = 4L * 1024L * 1024L
        internal const val TRIM_TARGET_BYTES = (MAX_LOG_BYTES * 3L) / 4L
        internal const val MAX_RETAINED_LINES = 8_000
        private const val NEWLINE_BYTE: Byte = '\n'.code.toByte()
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private val exportTimeFmt: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

        fun sanitizeKey(raw: String): String = raw.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9._-]"), "_").ifBlank { "default" }

        private fun esc(s: String): String = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")

        private fun unesc(s: String): String {
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        '\\' -> sb.append('\\')
                        't' -> sb.append('\t')
                        'n' -> sb.append('\n')
                        else -> sb.append(s[i + 1])
                    }
                    i += 2
                } else {
                    sb.append(ch)
                    i++
                }
            }
            return sb.toString()
        }

        fun encodeRecord(r: ChatLogRecord): String = "${r.timestampMs}\t${esc(r.channelKey)}\t${esc(r.channelLabel)}\t${esc(r.senderName)}\t${if (r.outgoing) "1" else "0"}\t${esc(r.message)}"

        fun decodeRecord(line: String): ChatLogRecord? {
            if (line.isBlank()) return null
            val parts = line.split('\t')
            if (parts.size < 6) return null
            val ts = parts[0].toLongOrNull() ?: return null
            return ChatLogRecord(
                timestampMs = ts,
                channelKey = unesc(parts[1]),
                channelLabel = unesc(parts[2]),
                senderName = unesc(parts[3]),
                outgoing = parts[4] == "1",
                message = unesc(parts[5]),
            )
        }

        /** Ordered list of distinct channels (`channelKey to displayLabel`) present in [records]. */
        fun channels(records: List<ChatLogRecord>): List<Pair<String, String>> {
            val map = LinkedHashMap<String, String>()
            map[CHANNEL_ALL] = "All"
            for (r in records) {
                if (r.channelKey.isNotBlank()) {
                    map[r.channelKey] = r.channelLabel.ifBlank { r.channelKey }
                }
            }
            return map.entries.map { it.key to it.value }
        }

        /** Pure case-insensitive search and channel filter over loaded [records]. */
        fun filter(
            records: List<ChatLogRecord>,
            query: String,
            channelKey: String = CHANNEL_ALL,
        ): List<ChatLogRecord> {
            val q = query.trim().lowercase(Locale.US)
            return records.filter { rec ->
                val channelOk = channelKey == CHANNEL_ALL || rec.channelKey == channelKey
                val queryOk = q.isEmpty() ||
                    rec.message.lowercase(Locale.US).contains(q) ||
                    rec.senderName.lowercase(Locale.US).contains(q) ||
                    rec.channelLabel.lowercase(Locale.US).contains(q)
                channelOk && queryOk
            }
        }

        /** Format filtered chat log records as a clean UTF-8 plain-text transcript for export/sharing. */
        fun formatPlainTextExport(
            records: List<ChatLogRecord>,
            accountLabel: String,
            channelLabel: String = "All Channels",
        ): String = buildString {
            appendLine("# Linkpoint Chat Log — $accountLabel ($channelLabel)")
            appendLine("# Entries: ${records.size}")
            appendLine()
            for (r in records) {
                val ts =
                    Instant.ofEpochMilli(r.timestampMs)
                        .atZone(ZoneId.systemDefault())
                        .format(exportTimeFmt)
                val dir = if (r.outgoing) "You" else r.senderName.ifBlank { "Unknown" }
                appendLine("[$ts] [${r.channelLabel}] $dir: ${r.message}")
            }
        }
    }
}

package app.linkpoint.core.model

import java.util.concurrent.atomic.AtomicLong

/** Active simulator console capability advertised by the current region. */
enum class RegionDebugConsoleCapability(val capabilityName: String?) {
    NONE(null),
    SIM_CONSOLE_ASYNC("SimConsoleAsync"),
    SIM_CONSOLE("SimConsole"),
}

/** Classification for entries rendered in the Region Debug Console transcript. */
enum class RegionDebugConsoleEntryKind {
    COMMAND,
    RESPONSE,
    ERROR,
    REGION_DIVIDER,
}

/** Typed failure reason for Region Debug Console command execution (pure JVM, localized in `:app`). */
sealed interface RegionDebugConsoleError {
    data object NotConnected : RegionDebugConsoleError
    data object PermissionDenied : RegionDebugConsoleError
    data object CapabilityUnavailable : RegionDebugConsoleError
    data class HttpError(val capabilityName: String, val statusCode: Int) : RegionDebugConsoleError
    data class RequestFailed(val detail: String? = null) : RegionDebugConsoleError
    data object Unknown : RegionDebugConsoleError
}

/** Single entry in the bounded Region Debug Console transcript. */
data class RegionDebugConsoleEntry(
    val id: Long,
    val kind: RegionDebugConsoleEntryKind,
    val text: String,
    val timestampMs: Long,
    val regionName: String? = null,
    val errorReason: RegionDebugConsoleError? = null,
)

/** Immutable snapshot of session-scoped Region Debug Console state exposed by [app.linkpoint.core.ViewerSession]. */
data class RegionDebugConsoleState(
    val entries: List<RegionDebugConsoleEntry> = emptyList(),
    val commandHistory: List<String> = emptyList(),
    val regionName: String? = null,
    val pendingCommand: Boolean = false,
)

/**
 * Thread-safe, bounded store for Region Debug Console commands, `SimConsoleResponse` replies,
 * HTTP/capability errors, and region-change dividers.
 *
 * Caps retained transcript entries at [maxEntries] (default 500) and command history at
 * [maxHistory] (default 100) so long administrative sessions cannot exhaust memory.
 */
class RegionDebugConsoleStore(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxHistory: Int = DEFAULT_MAX_HISTORY,
) {
    private val lock = Any()
    private val nextId = AtomicLong(1L)
    private val entries = ArrayDeque<RegionDebugConsoleEntry>()
    private val commandHistory = ArrayDeque<String>()
    private var currentRegionName: String? = null
    private var pendingCommand: Boolean = false

    fun appendCommand(
        command: String,
        timestampMs: Long,
        regionName: String?,
        setPending: Boolean = true,
    ): RegionDebugConsoleState = synchronized(lock) {
        if (!regionName.isNullOrBlank()) {
            currentRegionName = regionName
        }
        appendLocked(
            kind = RegionDebugConsoleEntryKind.COMMAND,
            text = command,
            timestampMs = timestampMs,
            regionName = currentRegionName,
        )
        if (commandHistory.lastOrNull() != command) {
            commandHistory.addLast(command)
            while (commandHistory.size > maxHistory) {
                commandHistory.removeFirst()
            }
        }
        if (setPending) {
            pendingCommand = true
        }
        snapshotLocked()
    }

    fun appendResponse(
        responseText: String,
        timestampMs: Long,
        regionName: String? = currentRegionName,
    ): RegionDebugConsoleState = synchronized(lock) {
        if (!regionName.isNullOrBlank()) {
            currentRegionName = regionName
        }
        pendingCommand = false
        appendLocked(
            kind = RegionDebugConsoleEntryKind.RESPONSE,
            text = responseText,
            timestampMs = timestampMs,
            regionName = currentRegionName,
        )
        snapshotLocked()
    }

    fun appendError(
        errorText: String,
        timestampMs: Long,
        regionName: String? = currentRegionName,
        errorReason: RegionDebugConsoleError? = null,
    ): RegionDebugConsoleState = synchronized(lock) {
        if (!regionName.isNullOrBlank()) {
            currentRegionName = regionName
        }
        pendingCommand = false
        appendLocked(
            kind = RegionDebugConsoleEntryKind.ERROR,
            text = errorText,
            timestampMs = timestampMs,
            regionName = currentRegionName,
            errorReason = errorReason,
        )
        snapshotLocked()
    }

    fun setPending(pending: Boolean): RegionDebugConsoleState = synchronized(lock) {
        pendingCommand = pending
        snapshotLocked()
    }

    fun onRegionChanged(
        newRegionName: String?,
        timestampMs: Long,
    ): RegionDebugConsoleState = synchronized(lock) {
        val normalizedNew = newRegionName?.trim()?.takeIf { it.isNotEmpty() }
        val previous = currentRegionName
        pendingCommand = false
        val changed = normalizedNew != null && previous != null && !normalizedNew.equals(previous, ignoreCase = true)
        if (changed && entries.isNotEmpty()) {
            appendLocked(
                kind = RegionDebugConsoleEntryKind.REGION_DIVIDER,
                text = normalizedNew,
                timestampMs = timestampMs,
                regionName = normalizedNew,
            )
        }
        if (normalizedNew != null) {
            currentRegionName = normalizedNew
        }
        snapshotLocked()
    }

    fun clearTranscript(): RegionDebugConsoleState = synchronized(lock) {
        entries.clear()
        pendingCommand = false
        snapshotLocked()
    }

    fun reset(): RegionDebugConsoleState = synchronized(lock) {
        entries.clear()
        commandHistory.clear()
        currentRegionName = null
        pendingCommand = false
        RegionDebugConsoleState()
    }

    fun snapshot(): RegionDebugConsoleState = synchronized(lock) {
        snapshotLocked()
    }

    private fun appendLocked(
        kind: RegionDebugConsoleEntryKind,
        text: String,
        timestampMs: Long,
        regionName: String?,
        errorReason: RegionDebugConsoleError? = null,
    ) {
        entries.addLast(
            RegionDebugConsoleEntry(
                id = nextId.getAndIncrement(),
                kind = kind,
                text = text,
                timestampMs = timestampMs,
                regionName = regionName,
                errorReason = errorReason,
            ),
        )
        while (entries.size > maxEntries) {
            entries.removeFirst()
        }
    }

    private fun snapshotLocked(): RegionDebugConsoleState = RegionDebugConsoleState(
        entries = entries.toList(),
        commandHistory = commandHistory.toList(),
        regionName = currentRegionName,
        pendingCommand = pendingCommand,
    )

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 500
        const val DEFAULT_MAX_HISTORY: Int = 100
    }
}

package app.linkpoint.core.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Typed failure reasons emitted by [TerrainRawXferManager] during RAW terrain transfers. */
sealed interface TerrainRawXferFailure {
    data object DownloadInitiateTimeout : TerrainRawXferFailure
    data object DownloadPacketTimeout : TerrainRawXferFailure
    data object UploadTimeout : TerrainRawXferFailure
    data class InvalidFileSize(val actualBytes: Int, val expectedBytes: Int) : TerrainRawXferFailure
    data object TruncatedHeaderPacket : TerrainRawXferFailure
    data class DownloadSizeExceeded(val declaredBytes: Int?, val maxBytes: Int) : TerrainRawXferFailure
    data class SimulatorAbortedDownload(val abortCode: Int) : TerrainRawXferFailure
    data class SimulatorAbortedUpload(val abortCode: Int) : TerrainRawXferFailure
    data object SessionDisconnected : TerrainRawXferFailure
    data class UploadPacketStalled(val packetNumber: Int) : TerrainRawXferFailure
}

/**
 * [IOException] carrying a typed [TerrainRawXferFailure] so UI layers can render localized
 * diagnostics without parsing or interpolating raw English exception text.
 */
class TerrainRawXferException(
    val failure: TerrainRawXferFailure,
    diagnosticMessage: String? = null,
    cause: Throwable? = null,
) : IOException(diagnosticMessage ?: failure.toString(), cause)

/**
 * Pure-JVM coordinator for Second Life / OpenSim RAW terrain file transfers over the
 * Xfer UDP protocol (`InitiateDownload`, `RequestXfer`, `SendXferPacket`, `ConfirmXferPacket`,
 * `AbortXfer`).
 *
 * - **Download RAW**: Caller sends `EstateOwnerMessage("terrain", ["download filename", filename])`.
 *   Simulator responds with `InitiateDownload(simFilename, viewerFilename)`, we send `RequestXfer`
 *   with `XFER_FILE_PATH_NONE`, and assemble incoming `SendXferPacket` chunks until EOF.
 * - **Upload RAW**: Caller validates payload size ([RAW_TERRAIN_EXPECTED_BYTES]), registers the
 *   payload by filename, and sends `EstateOwnerMessage("terrain", ["upload filename", filename])`.
 *   Simulator sends `RequestXfer(filename)` and we stream `SendXferPacket` chunks with bounded
 *   retry until `ConfirmXferPacket` acknowledges the final EOF packet.
 */
class TerrainRawXferManager(
    private val scope: CoroutineScope,
    private val sendPacket: (Outgoing) -> Unit,
    private val transferTimeoutMs: Long = DEFAULT_TRANSFER_TIMEOUT_MS,
    private val xferRetryIntervalMs: Long = DEFAULT_XFER_RETRY_INTERVAL_MS,
    private val xferMaxRetries: Int = DEFAULT_XFER_MAX_RETRIES,
) {
    private class PendingDownload(
        val requestedFilename: String,
        val onProgress: (Float) -> Unit,
        val initiateDeferred: CompletableDeferred<Incoming.InitiateDownload> = CompletableDeferred(),
        val completion: CompletableDeferred<ByteArray> = CompletableDeferred(),
    ) {
        @Volatile var xferId: Long? = null
        var expectedPacket: Int = 0
        var declaredSize: Int = -1
        val buffer = ByteArrayOutputStream()
        val futurePackets: MutableMap<Int, Incoming.SendXferPacket> = HashMap()
    }

    private class PendingUpload(
        val filename: String,
        val payload: ByteArray,
        val onProgress: (Float) -> Unit,
        val completion: CompletableDeferred<Unit> = CompletableDeferred(),
    ) {
        @Volatile var activeXferId: Long? = null
    }

    private class ActiveOutboundXfer(
        val xferId: Long,
        val upload: PendingUpload,
        val chunkSize: Int,
        val totalPackets: Int,
    ) {
        var currentPacket: Int = 0
        var retryJob: Job? = null
    }

    private val nextXferId = AtomicLong(0x74657272L shl 16) // distinct high namespace ("terr")
    private val pendingDownloadsByName = ConcurrentHashMap<String, PendingDownload>()
    private val activeDownloadsByXferId = ConcurrentHashMap<Long, PendingDownload>()
    private val pendingUploadsByName = ConcurrentHashMap<String, PendingUpload>()
    private val activeUploadsByXferId = ConcurrentHashMap<Long, ActiveOutboundXfer>()

    /**
     * Download a region's RAW heightmap file via `EstateOwnerMessage("terrain", ["download filename", ...])`
     * + `InitiateDownload` + inbound Xfer.
     */
    suspend fun downloadRawTerrain(
        filename: String,
        sendEstateDownloadRequest: (String) -> Unit,
        onProgress: (Float) -> Unit = {},
    ): ByteArray {
        val cleanName = sanitizeRawFilename(filename)
        val pending = PendingDownload(requestedFilename = cleanName, onProgress = onProgress)
        pendingDownloadsByName[cleanName] = pending
        try {
            sendEstateDownloadRequest(cleanName)
            val init = withTimeoutOrNull(transferTimeoutMs) { pending.initiateDeferred.await() }
                ?: throw TerrainRawXferException(TerrainRawXferFailure.DownloadInitiateTimeout)
            val xferId = nextXferId.incrementAndGet()
            pending.xferId = xferId
            activeDownloadsByXferId[xferId] = pending
            sendPacket(
                Messages.requestXfer(
                    xferId = xferId,
                    filename = init.simFilename,
                    filePath = Messages.XFER_FILE_PATH_NONE,
                    deleteOnCompletion = true,
                    useBigPackets = false,
                ),
            )
            return withTimeoutOrNull(transferTimeoutMs) { pending.completion.await() }
                ?: throw TerrainRawXferException(TerrainRawXferFailure.DownloadPacketTimeout)
        } finally {
            pendingDownloadsByName.remove(cleanName, pending)
            pending.xferId?.let { activeDownloadsByXferId.remove(it, pending) }
        }
    }

    /**
     * Upload a validated 256×256 13-channel RAW terrain payload (`851,968` bytes) via
     * `EstateOwnerMessage("terrain", ["upload filename", ...])` + outbound Xfer.
     */
    suspend fun uploadRawTerrain(
        filename: String,
        payload: ByteArray,
        sendEstateUploadRequest: (String) -> Unit,
        onProgress: (Float) -> Unit = {},
    ) {
        if (!isValidRawTerrainSize(payload.size)) {
            throw TerrainRawXferException(
                TerrainRawXferFailure.InvalidFileSize(
                    actualBytes = payload.size,
                    expectedBytes = RAW_TERRAIN_EXPECTED_BYTES,
                ),
            )
        }
        val cleanName = sanitizeRawFilename(filename)
        val pending = PendingUpload(filename = cleanName, payload = payload, onProgress = onProgress)
        pendingUploadsByName[cleanName] = pending
        try {
            sendEstateUploadRequest(cleanName)
            val completed = withTimeoutOrNull(transferTimeoutMs) { pending.completion.await() }
            if (completed == null) {
                throw TerrainRawXferException(TerrainRawXferFailure.UploadTimeout)
            }
        } finally {
            pendingUploadsByName.remove(cleanName, pending)
            pending.activeXferId?.let { id ->
                activeUploadsByXferId.remove(id)?.let { xfer ->
                    synchronized(xfer) {
                        xfer.retryJob?.cancel()
                        xfer.retryJob = null
                    }
                }
            }
        }
    }

    /** Handle incoming `InitiateDownload` from the simulator. Returns true if consumed. */
    fun onInitiateDownload(msg: Incoming.InitiateDownload): Boolean {
        val cleanViewer = msg.viewerFilename.trim().substringAfterLast('/').substringAfterLast('\\')
        val cleanSim = msg.simFilename.trim().substringAfterLast('/').substringAfterLast('\\')
        val pending = pendingDownloadsByName[cleanViewer]
            ?: pendingDownloadsByName[cleanSim]
            ?: pendingDownloadsByName.values.firstOrNull { !it.initiateDeferred.isCompleted }
            ?: return false
        val _ = pending.initiateDeferred.complete(msg)
        return true
    }

    /** Handle incoming `SendXferPacket` for an active RAW terrain download. Returns true if consumed. */
    fun onSendXferPacket(msg: Incoming.SendXferPacket): Boolean {
        val pending = activeDownloadsByXferId[msg.xferId] ?: return false
        synchronized(pending) {
            if (activeDownloadsByXferId[msg.xferId] !== pending) return false
            val pktNum = msg.packetNum
            if (pktNum < pending.expectedPacket) {
                sendPacket(Messages.confirmXferPacket(msg.xferId, pktNum.toLong()))
                return true
            }
            if (pktNum > pending.expectedPacket) {
                val distance = pktNum - pending.expectedPacket
                if (distance <= MAX_BUFFERED_XFER_PACKETS &&
                    pending.futurePackets.size < MAX_BUFFERED_XFER_PACKETS
                ) {
                    val _ = pending.futurePackets.putIfAbsent(pktNum, msg)
                }
                return true
            }
            var current: Incoming.SendXferPacket? = msg
            while (current != null) {
                if (current.packetNum == 0) {
                    if (current.data.size < 4) {
                        activeDownloadsByXferId.remove(msg.xferId, pending)
                        val _ = pending.completion.completeExceptionally(
                            TerrainRawXferException(TerrainRawXferFailure.TruncatedHeaderPacket),
                        )
                        return true
                    }
                    val declaredSize = WireReader(current.data).s32()
                    val payloadLen = current.data.size - 4
                    if (declaredSize < 0 || declaredSize > MAX_RAW_DOWNLOAD_BYTES || payloadLen > MAX_RAW_DOWNLOAD_BYTES) {
                        activeDownloadsByXferId.remove(msg.xferId, pending)
                        val _ = pending.completion.completeExceptionally(
                            TerrainRawXferException(
                                TerrainRawXferFailure.DownloadSizeExceeded(
                                    declaredBytes = declaredSize,
                                    maxBytes = MAX_RAW_DOWNLOAD_BYTES,
                                ),
                            ),
                        )
                        return true
                    }
                    pending.declaredSize = declaredSize
                    pending.buffer.write(current.data, 4, payloadLen)
                } else {
                    if (current.data.size > MAX_RAW_DOWNLOAD_BYTES - pending.buffer.size()) {
                        activeDownloadsByXferId.remove(msg.xferId, pending)
                        val _ = pending.completion.completeExceptionally(
                            TerrainRawXferException(
                                TerrainRawXferFailure.DownloadSizeExceeded(
                                    declaredBytes = null,
                                    maxBytes = MAX_RAW_DOWNLOAD_BYTES,
                                ),
                            ),
                        )
                        return true
                    }
                    pending.buffer.write(current.data)
                }
                pending.expectedPacket++
                sendPacket(Messages.confirmXferPacket(msg.xferId, current.packetNum.toLong()))
                val expectedTotal = if (pending.declaredSize > 0) pending.declaredSize else RAW_TERRAIN_EXPECTED_BYTES
                pending.onProgress((pending.buffer.size().toFloat() / expectedTotal.toFloat()).coerceIn(0f, 1f))
                if (current.isLastPacket) {
                    activeDownloadsByXferId.remove(msg.xferId, pending)
                    val assembled = pending.buffer.toByteArray().let { bytes ->
                        if (pending.declaredSize in 0 until bytes.size) bytes.copyOf(pending.declaredSize) else bytes
                    }
                    pending.onProgress(1f)
                    val _ = pending.completion.complete(assembled)
                    return true
                }
                current = pending.futurePackets.remove(pending.expectedPacket)
            }
        }
        return true
    }

    /** Handle incoming `RequestXfer` from the simulator for a pending RAW upload. Returns true if consumed. */
    fun onRequestXfer(msg: Incoming.RequestXfer): Boolean {
        val cleanName = msg.filename.trim().substringAfterLast('/').substringAfterLast('\\')
        val pending = pendingUploadsByName[cleanName]
            ?: pendingUploadsByName[msg.filename.trim()]
            ?: return false
        val existingId = pending.activeXferId
        if (existingId == msg.xferId && activeUploadsByXferId.containsKey(msg.xferId)) {
            return true
        }
        val chunkSize = if (msg.useBigPackets) BIG_XFER_CHUNK_BYTES else DEFAULT_XFER_CHUNK_BYTES
        val totalPackets = maxOf(1, (pending.payload.size + chunkSize - 1) / chunkSize)
        val xfer = ActiveOutboundXfer(
            xferId = msg.xferId,
            upload = pending,
            chunkSize = chunkSize,
            totalPackets = totalPackets,
        )
        pending.activeXferId = msg.xferId
        activeUploadsByXferId[msg.xferId] = xfer
        synchronized(xfer) {
            if (activeUploadsByXferId[msg.xferId] === xfer) {
                sendCurrentPacketLocked(xfer)
            }
        }
        return true
    }

    /** Handle incoming `ConfirmXferPacket` for an active RAW terrain upload. Returns true if consumed. */
    fun onConfirmXferPacket(msg: Incoming.ConfirmXferPacket): Boolean {
        val xfer = activeUploadsByXferId[msg.xferId] ?: return false
        synchronized(xfer) {
            if (activeUploadsByXferId[msg.xferId] !== xfer) return false
            if (msg.packetNum != xfer.currentPacket) return true
            xfer.retryJob?.cancel()
            xfer.retryJob = null
            val completedPackets = xfer.currentPacket + 1
            xfer.upload.onProgress((completedPackets.toFloat() / xfer.totalPackets.toFloat()).coerceIn(0f, 1f))
            if (completedPackets >= xfer.totalPackets) {
                activeUploadsByXferId.remove(msg.xferId, xfer)
                val _ = xfer.upload.completion.complete(Unit)
            } else {
                xfer.currentPacket++
                sendCurrentPacketLocked(xfer)
            }
        }
        return true
    }

    /** Handle incoming `AbortXfer` for any active RAW terrain download or upload. Returns true if consumed. */
    fun onAbortXfer(msg: Incoming.AbortXfer): Boolean {
        var consumed = false
        val dl = activeDownloadsByXferId.remove(msg.xferId)
        if (dl != null) {
            consumed = true
            val _ = dl.completion.completeExceptionally(
                TerrainRawXferException(TerrainRawXferFailure.SimulatorAbortedDownload(abortCode = msg.result)),
            )
        }
        val ul = activeUploadsByXferId.remove(msg.xferId)
        if (ul != null) {
            consumed = true
            synchronized(ul) {
                ul.retryJob?.cancel()
                ul.retryJob = null
            }
            val _ = ul.upload.completion.completeExceptionally(
                TerrainRawXferException(TerrainRawXferFailure.SimulatorAbortedUpload(abortCode = msg.result)),
            )
        }
        return consumed
    }

    /** Cancel all pending/active RAW terrain transfers (called on session disconnect/close). */
    fun cancelAll(diagnosticReason: String? = null) {
        val error = TerrainRawXferException(
            failure = TerrainRawXferFailure.SessionDisconnected,
            diagnosticMessage = diagnosticReason,
        )
        for ((_, dl) in pendingDownloadsByName) {
            val _ = dl.initiateDeferred.completeExceptionally(error)
            val _ = dl.completion.completeExceptionally(error)
        }
        pendingDownloadsByName.clear()
        for ((_, dl) in activeDownloadsByXferId) {
            val _ = dl.completion.completeExceptionally(error)
        }
        activeDownloadsByXferId.clear()
        for ((_, ul) in pendingUploadsByName) {
            val _ = ul.completion.completeExceptionally(error)
        }
        pendingUploadsByName.clear()
        for ((_, xfer) in activeUploadsByXferId) {
            synchronized(xfer) {
                xfer.retryJob?.cancel()
                xfer.retryJob = null
            }
            val _ = xfer.upload.completion.completeExceptionally(error)
        }
        activeUploadsByXferId.clear()
    }

    private fun sendCurrentPacketLocked(xfer: ActiveOutboundXfer) {
        val packetNum = xfer.currentPacket
        val start = packetNum * xfer.chunkSize
        val end = minOf(start + xfer.chunkSize, xfer.upload.payload.size)
        val chunk = xfer.upload.payload.copyOfRange(start, end)
        val isLast = packetNum + 1 >= xfer.totalPackets
        val totalPrefix = if (packetNum == 0) xfer.upload.payload.size else null
        val frame = Messages.sendXferPacket(
            xferId = xfer.xferId,
            packetNum = packetNum,
            payload = chunk,
            isLast = isLast,
            totalSizePrefix = totalPrefix,
        )
        sendPacket(frame)
        xfer.retryJob?.cancel()
        xfer.retryJob = scope.launch {
            repeat(xferMaxRetries) {
                delay(xferRetryIntervalMs)
                val shouldResend = synchronized(xfer) {
                    activeUploadsByXferId[xfer.xferId] === xfer && xfer.currentPacket == packetNum
                }
                if (!shouldResend) return@launch
                sendPacket(frame)
            }
            val timedOut = synchronized(xfer) {
                if (activeUploadsByXferId[xfer.xferId] === xfer && xfer.currentPacket == packetNum) {
                    activeUploadsByXferId.remove(xfer.xferId, xfer)
                    xfer.retryJob = null
                    true
                } else {
                    false
                }
            }
            if (timedOut) {
                val _ = xfer.upload.completion.completeExceptionally(
                    TerrainRawXferException(TerrainRawXferFailure.UploadPacketStalled(packetNumber = packetNum)),
                )
            }
        }
    }

    companion object {
        /** Standard Second Life 256×256 13-channel RAW terrain heightmap file size in bytes. */
        const val RAW_TERRAIN_EXPECTED_BYTES: Int = 256 * 256 * 13 // 851,968 bytes
        const val MAX_RAW_DOWNLOAD_BYTES: Int = 4 * 1024 * 1024 // 4 MiB safety cap (supports varregions too)
        const val DEFAULT_XFER_CHUNK_BYTES: Int = 1000
        const val BIG_XFER_CHUNK_BYTES: Int = 4096
        const val MAX_BUFFERED_XFER_PACKETS: Int = 64
        const val DEFAULT_TRANSFER_TIMEOUT_MS: Long = 120_000L
        const val DEFAULT_XFER_RETRY_INTERVAL_MS: Long = 3_000L
        const val DEFAULT_XFER_MAX_RETRIES: Int = 5

        fun isValidRawTerrainSize(byteCount: Int): Boolean = byteCount == RAW_TERRAIN_EXPECTED_BYTES

        fun sanitizeRawFilename(raw: String): String {
            val base = raw.trim()
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('_')
                .ifBlank { "region_terrain" }
            val withExt = if (base.endsWith(".raw", ignoreCase = true)) base else "$base.raw"
            return withExt.take(120)
        }
    }
}

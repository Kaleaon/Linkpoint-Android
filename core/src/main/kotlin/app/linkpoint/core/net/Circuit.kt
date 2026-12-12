package app.linkpoint.core.net

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A raw received message, before it is decoded into an [Incoming]. */
class Received(val id: Int, val body: ByteArray)

/**
 * One UDP circuit to a simulator: sequence numbers, reliable delivery (acks and resends), ping
 * replies and duplicate suppression. Decoding of the messages themselves is left to the caller.
 */
class Circuit @JvmOverloads constructor(
    private val scope: CoroutineScope,
    val remote: InetSocketAddress,
    private val resendIntervalMs: Long = 1_000,
    private val maxResends: Int = 5,
    private val ackIntervalMs: Long = 200,
    private val monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val pingSilenceMs: Long = 10_000,
    private val pingIntervalMs: Long = 5_000,
    private val maxUnansweredPings: Int = 3,
    endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
) {
    init {
        val addr = remote.address
            ?: throw EndpointBlockedException("Unresolved UDP circuit address: ${remote.hostString}")
        endpointPolicy.validateAddress(addr, remote.hostString)
    }

    private val socketLock = Any()
    private val pingLock = Any()
    @Volatile private var socket = DatagramSocket().apply { soTimeout = 500 }
    private val sequence = AtomicInteger(0)
    private val pingId = AtomicInteger(0)
    private class Pending(var bytes: ByteArray, var sentAt: Long, var tries: Int, val id: Int)
    private val pending = ConcurrentHashMap<Int, Pending>()
    private val toAck = java.util.Collections.synchronizedList(ArrayList<Int>())
    private val seen = LinkedHashSet<Int>()
    private val sendQueue = Channel<ByteArray>(Channel.UNLIMITED)
    private val jobs = ArrayList<Job>()
    @Volatile private var closed = false
    @Volatile var lastReceivedAt: Long = monotonicClock(); private set
    private var pingSilenceAnchorAt: Long = lastReceivedAt
    private var lastPingSentAt: Long = 0L
    private var unansweredPings: Int = 0
    internal val unansweredPingCount: Int get() = synchronized(pingLock) { unansweredPings }
    @Volatile var isTimedOut: Boolean = false; private set

    /**
     * When a datagram last arrived on the *current* socket (0 = none yet). [rebind] resets
     * this, and a datagram received on the pre-rebind socket never stamps it, so a handover
     * probe can tell "the simulator answered on the new socket" apart from a stale
     * pre-handover datagram that was only processed after the rebind. The stamp/reset pair
     * is serialized on [socketLock] against the socket swap, so the distinction is exact
     * rather than a wall-clock comparison against a baseline captured before the rebind.
     */
    @Volatile var lastReceivedOnCurrentSocketAt: Long = 0L; private set

    private val _messages = MutableSharedFlow<Received>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<Received> = _messages

    /** Reliable messages that never got an ack after all resends (their message numbers). */
    private val _lost = MutableSharedFlow<Int>(extraBufferCapacity = 16)
    val lost: SharedFlow<Int> = _lost

    /** Emits when [maxUnansweredPings] consecutive StartPingCheck probes go unanswered. */
    private val _timedOut = MutableSharedFlow<Unit>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val timedOut: SharedFlow<Unit> = _timedOut

    val localPort: Int get() = socket.localPort

    fun start() {
        jobs += scope.launch(Dispatchers.IO) { sendLoop() }
        jobs += scope.launch(Dispatchers.IO) { receiveLoop() }
        jobs += scope.launch(Dispatchers.IO) { maintenanceLoop() }
    }

    /**
     * Replaces the underlying [DatagramSocket] in place so a mobile network interface handover
     * (e.g. Wi-Fi to cellular) can resume UDP traffic without resetting [sequence], [pending],
     * [toAck], or [seen]. Unacknowledged reliable packets are queued for immediate retransmission
     * over the newly bound socket, and ping failure counters are reset so keepalive probing resumes.
     */
    fun rebind(): Boolean {
        if (closed) return false
        val old: DatagramSocket
        synchronized(socketLock) {
            if (closed) return false
            val fresh = DatagramSocket().apply { soTimeout = 500 }
            old = socket
            socket = fresh
            lastReceivedOnCurrentSocketAt = 0L
        }
        runCatching { old.close() }.getOrNull()
        val now = monotonicClock()
        synchronized(pingLock) {
            pingSilenceAnchorAt = now
            lastPingSentAt = 0L
            unansweredPings = 0
            isTimedOut = false
        }
        for ((_, p) in pending) {
            p.sentAt = now
            transmit(p.bytes)
        }
        return true
    }

    fun send(msg: Outgoing) {
        if (closed) return
        val seq = sequence.incrementAndGet()
        val flags = if (msg.reliable) PacketFlags.RELIABLE else 0
        val bytes = PacketCodec.encode(seq, flags, msg.id, msg.body)
        if (msg.reliable) pending[seq] = Pending(bytes, monotonicClock(), 0, msg.id)
        transmit(bytes)
    }

    private fun transmit(bytes: ByteArray) {
        if (closed) return
        sendQueue.trySend(bytes)
    }

    private suspend fun sendLoop() {
        for (bytes in sendQueue) {
            if (closed) return
            val s = socket
            try {
                s.send(DatagramPacket(bytes, bytes.size, remote))
            } catch (_: java.io.IOException) {
                if (!closed && socket !== s) {
                    runCatching { socket.send(DatagramPacket(bytes, bytes.size, remote)) }.getOrNull()
                }
                /* socket closed or network down; resend logic covers reliable messages */
            }
        }
    }

    private fun receiveLoop() {
        val buf = ByteArray(2048)
        while (!closed) {
            val dp = DatagramPacket(buf, buf.size)
            val s = socket
            try { s.receive(dp) } catch (_: java.net.SocketTimeoutException) { continue } catch (_: java.io.IOException) { if (closed) return else continue }
            // Only accept datagrams from the simulator this circuit talks to.
            if (dp.address != remote.address || dp.port != remote.port) continue
            val packet = try { PacketCodec.decode(buf, dp.length) } catch (_: IllegalArgumentException) { continue }
            val now = monotonicClock()
            lastReceivedAt = now
            // Only a datagram that arrived on the socket still current now proves the
            // post-rebind path works; one queued on the old socket must not stamp this.
            synchronized(socketLock) {
                if (socket === s) lastReceivedOnCurrentSocketAt = if (now == 0L) 1L else now
            }
            synchronized(pingLock) {
                pingSilenceAnchorAt = now
                lastPingSentAt = 0L
                unansweredPings = 0
                isTimedOut = false
            }
            handle(packet)
        }
    }

    private fun handle(p: Packet) {
        for (a in p.acks) pending.remove(a)
        if (p.reliable) {
            toAck.add(p.sequence)
            // Duplicate suppression: a resent packet is acked again but delivered once.
            val fresh = synchronized(seen) {
                val added = seen.add(p.sequence)
                if (seen.size > 2048) seen.remove(seen.first())
                added
            }
            if (!fresh) return
        }
        when (p.messageId) {
            Msg.PacketAck -> {
                val r = WireReader(p.body)
                try { repeat(r.u8()) { pending.remove(r.u32().toInt()) } } catch (_: IllegalArgumentException) { /* truncated ack list */ }
            }
            Msg.StartPingCheck -> if (p.body.isNotEmpty()) send(Messages.completePingCheck(p.body[0].toInt() and 0xFF))
            Msg.CompletePingCheck -> Unit
            else -> _messages.tryEmit(Received(p.messageId, p.body))
        }
    }

    private suspend fun maintenanceLoop() {
        var sinceResend = 0L
        while (scope.isActive && !closed) {
            delay(ackIntervalMs)
            flushAcks()
            sinceResend += ackIntervalMs
            if (sinceResend >= resendIntervalMs / 2) { sinceResend = 0; resend() }
            checkPing(monotonicClock())
        }
    }

    private fun checkPing(now: Long) {
        var shouldSendPing = false
        var shouldEmitTimeout = false
        synchronized(pingLock) {
            if (isTimedOut) return
            if (unansweredPings == 0) {
                if (now - pingSilenceAnchorAt >= pingSilenceMs) {
                    unansweredPings = 1
                    lastPingSentAt = now
                    shouldSendPing = true
                }
            } else if (now - lastPingSentAt >= pingIntervalMs) {
                if (unansweredPings >= maxUnansweredPings) {
                    isTimedOut = true
                    shouldEmitTimeout = true
                } else {
                    unansweredPings++
                    lastPingSentAt = now
                    shouldSendPing = true
                }
            }
        }
        if (shouldSendPing) {
            val id = pingId.incrementAndGet() and 0xFF
            val oldest = pending.keys.minOrNull() ?: 0
            send(Messages.startPingCheck(id, oldest))
        } else if (shouldEmitTimeout) {
            _timedOut.tryEmit(Unit)
        }
    }

    private fun flushAcks() {
        val batch: List<Int> = synchronized(toAck) { val c = ArrayList(toAck); toAck.clear(); c }
        for (chunk in batch.chunked(255)) send(Messages.packetAck(chunk))
    }

    private fun resend() {
        val now = monotonicClock()
        for ((seq, p) in pending) {
            if (now - p.sentAt < resendIntervalMs) continue
            if (p.tries >= maxResends) { pending.remove(seq); _lost.tryEmit(p.id); continue }
            p.tries++; p.sentAt = now
            val resentBytes = p.bytes.copyOf().also { it[0] = (it[0].toInt() or PacketFlags.RESENT).toByte() }
            p.bytes = resentBytes
            transmit(resentBytes)
        }
    }

    fun close() {
        closed = true
        sendQueue.close()
        jobs.forEach { it.cancel() }
        synchronized(socketLock) {
            runCatching { socket.close() }.getOrNull()
        }
    }

    companion object {
        @JvmOverloads
        fun to(
            scope: CoroutineScope,
            host: String,
            port: Int,
            endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
        ): Circuit {
            val addr = endpointPolicy.resolveAndValidate(host).first()
            return Circuit(
                scope,
                InetSocketAddress(addr, port),
                monotonicClock = monotonicClock,
                endpointPolicy = endpointPolicy,
            )
        }
    }
}

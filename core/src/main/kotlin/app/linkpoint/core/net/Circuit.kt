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
    private val pingIntervalMs: Long = 5_000,
    private val pingTimeoutMs: Long = 5_000,
    private val maxMissedPings: Int = 3,
    private val clock: () -> Long = System::currentTimeMillis,
    endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
) {
    init {
        val addr = remote.address
            ?: throw EndpointBlockedException("Unresolved UDP circuit address: ${remote.hostString}")
        endpointPolicy.validateAddress(addr, remote.hostString)
    }

    private val socketLock = Any()
    @Volatile private var socket = DatagramSocket().apply { soTimeout = 500 }
    private val sequence = AtomicInteger(0)
    private val pingSequence = AtomicInteger(0)
    private class Pending(var bytes: ByteArray, var sentAt: Long, var tries: Int, val id: Int)
    private val pending = ConcurrentHashMap<Int, Pending>()
    private val toAck = java.util.Collections.synchronizedList(ArrayList<Int>())
    private val seen = LinkedHashSet<Int>()
    private val sendQueue = Channel<ByteArray>(Channel.UNLIMITED)
    private val jobs = ArrayList<Job>()
    @Volatile private var closed = false
    @Volatile var lastReceivedAt: Long = clock(); private set
    @Volatile var lastPongAt: Long = 0L; private set
    @Volatile var lastPingRttMs: Long = -1L; private set
    @Volatile var unansweredPings: Int = 0; private set
    private val pingLock = Any()
    private var lastPingId: Int = -1
    private var lastPingSentAt: Long = clock()
    private var awaitingPong: Boolean = false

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

    /** Emits the consecutive unanswered ping count when [maxMissedPings] keepalive pings time out. */
    private val _pingTimeout = MutableSharedFlow<Int>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val pingTimeout: SharedFlow<Int> = _pingTimeout

    val localPort: Int get() = socket.localPort

    fun start() {
        synchronized(pingLock) {
            lastPingSentAt = clock()
            awaitingPong = false
            unansweredPings = 0
        }
        jobs += scope.launch(Dispatchers.IO) { sendLoop() }
        jobs += scope.launch(Dispatchers.IO) { receiveLoop() }
        jobs += scope.launch(Dispatchers.IO) { maintenanceLoop() }
    }

    /**
     * Replaces the underlying [DatagramSocket] in place so a mobile network interface handover
     * (e.g. Wi-Fi to cellular) can resume UDP traffic without resetting [sequence], [pending],
     * [toAck], or [seen]. Unacknowledged reliable packets are queued for immediate retransmission
     * over the newly bound socket.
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
        val now = clock()
        synchronized(pingLock) {
            awaitingPong = false
            unansweredPings = 0
            lastPingSentAt = now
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
        val bytes = if (msg.zeroCoded) {
            PacketCodec.encodeZeroCoded(seq, flags, msg.id, msg.body)
        } else {
            PacketCodec.encode(seq, flags, msg.id, msg.body)
        }
        if (msg.reliable) pending[seq] = Pending(bytes, clock(), 0, msg.id)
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
            val receivedAt = clock()
            lastReceivedAt = receivedAt
            // Only a datagram that arrived on the socket still current now proves the
            // post-rebind path works; one queued on the old socket must not stamp this.
            synchronized(socketLock) {
                if (socket === s) lastReceivedOnCurrentSocketAt = receivedAt
            }
            val packet = try { PacketCodec.decode(buf, dp.length) } catch (_: IllegalArgumentException) { continue }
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
            Msg.CompletePingCheck -> if (p.body.isNotEmpty()) handleCompletePingCheck(p.body[0].toInt() and 0xFF)
            else -> _messages.tryEmit(Received(p.messageId, p.body))
        }
    }

    private fun handleCompletePingCheck(pingId: Int) {
        val now = clock()
        synchronized(pingLock) {
            lastPongAt = now
            if (awaitingPong && pingId == lastPingId) {
                lastPingRttMs = (now - lastPingSentAt).coerceAtLeast(0L)
            }
            awaitingPong = false
            unansweredPings = 0
        }
    }

    private fun sendPingCheckNow(now: Long) {
        val id = pingSequence.incrementAndGet() and 0xFF
        val oldestUnacked = pending.keys.minOrNull() ?: 0
        synchronized(pingLock) {
            lastPingId = id
            lastPingSentAt = now
            awaitingPong = true
        }
        send(Messages.startPingCheck(id, oldestUnacked))
    }

    private fun checkPingKeepalive() {
        if (pingIntervalMs <= 0L || closed) return
        val now = clock()
        var shouldSendPing = false
        var timedOutCount = 0
        synchronized(pingLock) {
            if (awaitingPong) {
                if (now - lastPingSentAt >= pingTimeoutMs) {
                    val missed = unansweredPings + 1
                    unansweredPings = missed
                    if (missed >= maxMissedPings) {
                        awaitingPong = false
                        lastPingSentAt = now
                        timedOutCount = missed
                    } else {
                        shouldSendPing = true
                    }
                }
            } else if (now - lastPingSentAt >= pingIntervalMs) {
                shouldSendPing = true
            }
        }
        if (timedOutCount > 0) {
            _pingTimeout.tryEmit(timedOutCount)
        } else if (shouldSendPing) {
            sendPingCheckNow(now)
        }
    }

    private suspend fun maintenanceLoop() {
        var sinceResend = 0L
        while (scope.isActive && !closed) {
            delay(ackIntervalMs)
            flushAcks()
            sinceResend += ackIntervalMs
            if (sinceResend >= resendIntervalMs / 2) { sinceResend = 0; resend() }
            checkPingKeepalive()
        }
    }

    private fun flushAcks() {
        val batch: List<Int> = synchronized(toAck) { val c = ArrayList(toAck); toAck.clear(); c }
        for (chunk in batch.chunked(255)) send(Messages.packetAck(chunk))
    }

    private fun resend() {
        val now = clock()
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
        ): Circuit {
            val addr = endpointPolicy.resolveAndValidate(host).first()
            return Circuit(scope, InetSocketAddress(addr, port), endpointPolicy = endpointPolicy)
        }
    }
}

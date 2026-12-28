package app.linkpoint.core.net

import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Unwrapped payload and original source address decoded from a SOCKS5 UDP relay datagram
 * (RFC 1928 Section 7).
 */
class Socks5UdpDatagram(
    val sourceAddress: InetAddress,
    val sourcePort: Int,
    val payload: ByteArray,
    val payloadOffset: Int,
    val payloadLength: Int,
)

/** Typed failure category for [ProxyTestResult.Failure]. */
enum class ProxyTestFailureKind {
    INVALID_CONFIG,
    SOCKS5_FAILED,
    HTTP_UNREACHABLE,
}

/** Result of running [ProxyReachabilityTester.testProxy]. */
sealed class ProxyTestResult {
    data class Success(
        val summary: String,
        val latencyMs: Long,
        val directConnection: Boolean = false,
        val socks5Verified: Boolean = false,
        val httpReachable: Boolean = false,
    ) : ProxyTestResult()

    data class Failure(
        val message: String,
        val kind: ProxyTestFailureKind = ProxyTestFailureKind.INVALID_CONFIG,
        val validationError: ProxyValidationResult.Invalid? = null,
        val host: String? = null,
        val port: Int? = null,
        val cause: IOException? = null,
    ) : ProxyTestResult()
}

/**
 * Active RFC 1928 SOCKS5 `UDP ASSOCIATE` relay session holding the persistent TCP control
 * connection, the local [DatagramSocket], and the negotiated UDP [relayAddress].
 *
 * Per RFC 1928 Section 6, the UDP association terminates when the TCP control connection closes,
 * so [controlSocket] MUST remain open for the lifetime of this session and be closed alongside
 * [udpSocket] on teardown or network rebind.
 */
class Socks5UdpRelaySession(
    val controlSocket: Socket,
    val udpSocket: DatagramSocket,
    val relayAddress: InetSocketAddress,
) : AutoCloseable {
    override fun close() {
        val _ = runCatching { udpSocket.close() }
        val _ = runCatching { controlSocket.close() }
    }
}

/**
 * Clean-room RFC 1928 (SOCKS5) and RFC 1929 (Username/Password Authentication) protocol
 * implementation supporting both `UDP ASSOCIATE` (for simulator [Circuit] traffic) and
 * `CONNECT` (for HTTP/HTTPS tunneling).
 */
object Socks5Protocol {
    const val VERSION: Byte = 0x05
    const val METHOD_NO_AUTH: Byte = 0x00
    const val METHOD_USERNAME_PASSWORD: Byte = 0x02
    const val METHOD_NO_ACCEPTABLE: Byte = 0xFF.toByte()

    const val AUTH_SUBNEG_VERSION: Byte = 0x01
    const val AUTH_STATUS_SUCCESS: Byte = 0x00

    const val CMD_CONNECT: Byte = 0x01
    const val CMD_UDP_ASSOCIATE: Byte = 0x03

    const val RSV: Byte = 0x00

    const val ATYP_IPV4: Byte = 0x01
    const val ATYP_DOMAIN: Byte = 0x03
    const val ATYP_IPV6: Byte = 0x04

    const val REP_SUCCEEDED: Byte = 0x00

    const val DEFAULT_HANDSHAKE_TIMEOUT_MS: Int = 10_000

    /**
     * Performs the RFC 1928 method selection handshake and, when selected by the server,
     * RFC 1929 username/password subnegotiation on [socket].
     */
    @Throws(IOException::class)
    fun negotiateAuth(
        socket: Socket,
        endpoint: Socks5ProxyEndpoint,
    ) {
        val out = socket.getOutputStream()
        val input = DataInputStream(socket.getInputStream())

        val methods = if (endpoint.usesPasswordAuth) {
            byteArrayOf(METHOD_NO_AUTH, METHOD_USERNAME_PASSWORD)
        } else {
            byteArrayOf(METHOD_NO_AUTH)
        }
        val greeting = ByteArray(2 + methods.size)
        greeting[0] = VERSION
        greeting[1] = methods.size.toByte()
        methods.copyInto(greeting, destinationOffset = 2)
        out.write(greeting)
        out.flush()

        val respVersion = input.readByte()
        val chosenMethod = input.readByte()
        if (respVersion != VERSION) {
            throw IOException("SOCKS5 proxy replied with unexpected protocol version ${respVersion.toInt() and 0xFF}")
        }
        when (chosenMethod) {
            METHOD_NO_AUTH -> return

            METHOD_USERNAME_PASSWORD -> {
                if (!endpoint.usesPasswordAuth) {
                    throw IOException("SOCKS5 proxy requires username/password authentication")
                }
                performUsernamePasswordAuth(out, input, endpoint.username, endpoint.password)
            }

            METHOD_NO_ACCEPTABLE -> {
                throw IOException("SOCKS5 proxy rejected offered authentication methods")
            }

            else -> {
                throw IOException("SOCKS5 proxy selected unsupported auth method ${chosenMethod.toInt() and 0xFF}")
            }
        }
    }

    @Throws(IOException::class)
    private fun performUsernamePasswordAuth(
        out: OutputStream,
        input: DataInputStream,
        username: String,
        password: String,
    ) {
        val userBytes = username.toByteArray(Charsets.UTF_8)
        val passBytes = password.toByteArray(Charsets.UTF_8)
        if (userBytes.size > ProxyConfig.MAX_SOCKS5_CREDENTIAL_BYTES ||
            passBytes.size > ProxyConfig.MAX_SOCKS5_CREDENTIAL_BYTES
        ) {
            throw IOException("SOCKS5 credentials exceed RFC 1929 255-byte limit")
        }
        val req = ByteArray(3 + userBytes.size + passBytes.size)
        req[0] = AUTH_SUBNEG_VERSION
        req[1] = userBytes.size.toByte()
        userBytes.copyInto(req, destinationOffset = 2)
        req[2 + userBytes.size] = passBytes.size.toByte()
        passBytes.copyInto(req, destinationOffset = 3 + userBytes.size)
        out.write(req)
        out.flush()

        val authVer = input.readByte()
        val authStatus = input.readByte()
        if (authVer != AUTH_SUBNEG_VERSION) {
            throw IOException("SOCKS5 auth subnegotiation returned unexpected version ${authVer.toInt() and 0xFF}")
        }
        if (authStatus != AUTH_STATUS_SUCCESS) {
            throw IOException("SOCKS5 username/password authentication failed (status=${authStatus.toInt() and 0xFF})")
        }
    }

    /**
     * Sends an RFC 1928 `CONNECT` command over an already-authenticated SOCKS5 [socket]
     * targeting [targetHost] / [targetAddress] and [targetPort].
     */
    @Throws(IOException::class)
    fun sendConnect(
        socket: Socket,
        targetHost: String?,
        targetAddress: InetAddress?,
        targetPort: Int,
    ): InetSocketAddress {
        val out = socket.getOutputStream()
        val input = DataInputStream(socket.getInputStream())
        val req = buildCommandRequest(CMD_CONNECT, targetHost, targetAddress, targetPort)
        out.write(req)
        out.flush()
        return readCommandReply(input, socket.inetAddress)
    }

    /**
     * Opens a TCP control connection to [endpoint], negotiates authentication and RFC 1928
     * `UDP ASSOCIATE`, and binds a local UDP socket via [udpSocketFactory].
     */
    @Throws(IOException::class)
    fun openUdpAssociate(
        endpoint: Socks5ProxyEndpoint,
        udpSocketFactory: () -> DatagramSocket,
        timeoutMs: Int = DEFAULT_HANDSHAKE_TIMEOUT_MS,
    ): Socks5UdpRelaySession {
        val control = Socket()
        var udpSocket: DatagramSocket? = null
        try {
            control.soTimeout = timeoutMs
            control.keepAlive = true
            control.connect(InetSocketAddress(endpoint.host, endpoint.port), timeoutMs)
            negotiateAuth(control, endpoint)

            val out = control.getOutputStream()
            val input = DataInputStream(control.getInputStream())
            // RFC 1928 Section 4: 0.0.0.0:0 requests an association usable from any local port/address.
            val req = buildCommandRequest(
                command = CMD_UDP_ASSOCIATE,
                targetHost = null,
                targetAddress = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0)),
                targetPort = 0,
            )
            out.write(req)
            out.flush()

            val relayAddress = readCommandReply(input, control.inetAddress)
            if (relayAddress.port !in ProxyConfig.MIN_PORT..ProxyConfig.MAX_PORT) {
                throw IOException("SOCKS5 UDP ASSOCIATE returned invalid relay port ${relayAddress.port}")
            }
            // Clear handshake read timeout so control socket stays idle without timing out.
            control.soTimeout = 0
            udpSocket = udpSocketFactory()
            return Socks5UdpRelaySession(
                controlSocket = control,
                udpSocket = udpSocket,
                relayAddress = relayAddress,
            )
        } catch (t: Throwable) {
            val _ = runCatching { udpSocket?.close() }
            val _ = runCatching { control.close() }
            if (t is IOException) throw t
            throw IOException("Failed to establish SOCKS5 UDP ASSOCIATE: ${t.message}", t)
        }
    }

    /**
     * Encapsulates a raw UDP [payload] for [destAddress]:[destPort] in an RFC 1928 Section 7
     * SOCKS5 UDP request header (`RSV=0x0000`, `FRAG=0x00`, `ATYP`, `DST.ADDR`, `DST.PORT`, `DATA`).
     */
    fun encapsulateUdp(
        destAddress: InetAddress,
        destPort: Int,
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
    ): ByteArray {
        val addrBytes = destAddress.address
        val atyp = when (addrBytes.size) {
            4 -> ATYP_IPV4
            16 -> ATYP_IPV6
            else -> throw IllegalArgumentException("Unsupported destination IP byte length: ${addrBytes.size}")
        }
        val headerLen = 4 + addrBytes.size + 2
        val out = ByteArray(headerLen + length)
        out[0] = RSV
        out[1] = RSV
        out[2] = 0x00 // FRAG = 0 (unfragmented)
        out[3] = atyp
        addrBytes.copyInto(out, destinationOffset = 4)
        val portOffset = 4 + addrBytes.size
        out[portOffset] = ((destPort ushr 8) and 0xFF).toByte()
        out[portOffset + 1] = (destPort and 0xFF).toByte()
        payload.copyInto(out, destinationOffset = headerLen, startIndex = offset, endIndex = offset + length)
        return out
    }

    /**
     * Unwraps an RFC 1928 Section 7 SOCKS5 UDP datagram from [buffer] (`0 until length`).
     * Returns `null` if the datagram is truncated, fragmented (`FRAG != 0`), or malformed.
     */
    fun unwrapUdp(buffer: ByteArray, length: Int): Socks5UdpDatagram? {
        if (length < 10) return null
        if (buffer[0] != RSV || buffer[1] != RSV) return null
        if (buffer[2].toInt() != 0) return null // RFC 1928: drop fragmented UDP datagrams
        val atyp = buffer[3]
        var pos = 4
        val address: InetAddress = when (atyp) {
            ATYP_IPV4 -> {
                if (length < pos + 4 + 2) return null
                val bytes = buffer.copyOfRange(pos, pos + 4)
                pos += 4
                InetAddress.getByAddress(bytes)
            }

            ATYP_IPV6 -> {
                if (length < pos + 16 + 2) return null
                val bytes = buffer.copyOfRange(pos, pos + 16)
                pos += 16
                InetAddress.getByAddress(bytes)
            }

            ATYP_DOMAIN -> {
                if (length < pos + 1) return null
                val domainLen = buffer[pos].toInt() and 0xFF
                pos += 1
                if (domainLen == 0 || length < pos + domainLen + 2) return null
                val host = String(buffer, pos, domainLen, Charsets.UTF_8)
                pos += domainLen
                runCatching { InetAddress.getByName(host) }.getOrNull() ?: return null
            }

            else -> return null
        }
        val port = ((buffer[pos].toInt() and 0xFF) shl 8) or (buffer[pos + 1].toInt() and 0xFF)
        pos += 2
        val payloadLen = length - pos
        if (payloadLen < 0) return null
        return Socks5UdpDatagram(
            sourceAddress = address,
            sourcePort = port,
            payload = buffer,
            payloadOffset = pos,
            payloadLength = payloadLen,
        )
    }

    private fun buildCommandRequest(
        command: Byte,
        targetHost: String?,
        targetAddress: InetAddress?,
        targetPort: Int,
    ): ByteArray {
        val header = when {
            targetAddress != null -> {
                val addrBytes = targetAddress.address
                val atyp = when (addrBytes.size) {
                    4 -> ATYP_IPV4
                    16 -> ATYP_IPV6
                    else -> throw IllegalArgumentException("Unsupported IP byte length: ${addrBytes.size}")
                }
                ByteArray(4 + addrBytes.size + 2).apply {
                    this[0] = VERSION
                    this[1] = command
                    this[2] = RSV
                    this[3] = atyp
                    addrBytes.copyInto(this, destinationOffset = 4)
                    this[4 + addrBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
                    this[5 + addrBytes.size] = (targetPort and 0xFF).toByte()
                }
            }

            !targetHost.isNullOrEmpty() -> {
                val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
                if (hostBytes.size > 255) {
                    throw IllegalArgumentException("SOCKS5 target hostname exceeds 255 bytes")
                }
                ByteArray(4 + 1 + hostBytes.size + 2).apply {
                    this[0] = VERSION
                    this[1] = command
                    this[2] = RSV
                    this[3] = ATYP_DOMAIN
                    this[4] = hostBytes.size.toByte()
                    hostBytes.copyInto(this, destinationOffset = 5)
                    this[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
                    this[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
                }
            }

            else -> throw IllegalArgumentException("Either targetAddress or targetHost must be specified")
        }
        return header
    }

    @Throws(IOException::class)
    private fun readCommandReply(
        input: DataInputStream,
        fallbackProxyAddress: InetAddress,
    ): InetSocketAddress {
        val ver = input.readByte()
        val rep = input.readByte()
        val _ = input.readByte() // RSV
        val atyp = input.readByte()

        if (ver != VERSION) {
            throw IOException("SOCKS5 reply had unexpected version ${ver.toInt() and 0xFF}")
        }
        if (rep != REP_SUCCEEDED) {
            throw IOException("SOCKS5 command failed: ${replyCodeMessage(rep)}")
        }

        val boundAddress: InetAddress = when (atyp) {
            ATYP_IPV4 -> {
                val addrBytes = ByteArray(4)
                input.readFully(addrBytes)
                val parsed = InetAddress.getByAddress(addrBytes)
                if (parsed.isAnyLocalAddress) fallbackProxyAddress else parsed
            }

            ATYP_IPV6 -> {
                val addrBytes = ByteArray(16)
                input.readFully(addrBytes)
                val parsed = InetAddress.getByAddress(addrBytes)
                if (parsed.isAnyLocalAddress) fallbackProxyAddress else parsed
            }

            ATYP_DOMAIN -> {
                val len = input.readUnsignedByte()
                val hostBytes = ByteArray(len)
                input.readFully(hostBytes)
                val host = String(hostBytes, Charsets.UTF_8)
                InetAddress.getByName(host)
            }

            else -> throw IOException("SOCKS5 reply contained unsupported ATYP ${atyp.toInt() and 0xFF}")
        }
        val boundPort = input.readUnsignedShort()
        return InetSocketAddress(boundAddress, boundPort)
    }

    fun replyCodeMessage(rep: Byte): String = when (rep.toInt() and 0xFF) {
        0x00 -> "succeeded"
        0x01 -> "general SOCKS server failure"
        0x02 -> "connection not allowed by ruleset"
        0x03 -> "network unreachable"
        0x04 -> "host unreachable"
        0x05 -> "connection refused"
        0x06 -> "TTL expired"
        0x07 -> "command not supported"
        0x08 -> "address type not supported"
        else -> "error code ${rep.toInt() and 0xFF}"
    }
}

/**
 * Validates and probes configured HTTP and SOCKS5 proxies before login.
 */
object ProxyReachabilityTester {
    const val DEFAULT_TIMEOUT_MS: Int = 5_000

    /**
     * Validates [config] syntax/ranges and performs active TCP reachability (HTTP proxy)
     * and RFC 1928/1929 `UDP ASSOCIATE` handshake (SOCKS5 proxy) checks.
     */
    fun testProxy(
        config: ProxyConfig,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    ): ProxyTestResult {
        when (val validation = config.validate()) {
            is ProxyValidationResult.Invalid -> return ProxyTestResult.Failure(
                message = validation.message,
                kind = ProxyTestFailureKind.INVALID_CONFIG,
                validationError = validation,
            )

            ProxyValidationResult.Valid -> Unit
        }
        if (!config.isAnyProxyEnabled) {
            return ProxyTestResult.Success(
                summary = "Direct connection active (no proxy enabled)",
                latencyMs = 0L,
                directConnection = true,
            )
        }

        val startNs = System.nanoTime()
        val verifiedParts = mutableListOf<String>()
        var socks5Verified = false
        var httpReachable = false

        val socks5 = config.activeSocks5UdpProxy()
        if (socks5 != null) {
            try {
                Socks5Protocol.openUdpAssociate(
                    endpoint = socks5,
                    udpSocketFactory = ::DatagramSocket,
                    timeoutMs = timeoutMs,
                ).use {
                    // Handshake + UDP ASSOCIATE succeeded.
                }
                socks5Verified = true
                val _ = verifiedParts.add("SOCKS5 handshake verified")
            } catch (e: IOException) {
                return ProxyTestResult.Failure(
                    message = "SOCKS5 proxy (${socks5.host}:${socks5.port}) failed: ${e.message ?: e::class.simpleName}",
                    kind = ProxyTestFailureKind.SOCKS5_FAILED,
                    host = socks5.host,
                    port = socks5.port,
                    cause = e,
                )
            }
        }

        if (config.httpEnabled) {
            val host = ProxyConfig.normalizeHost(config.httpHost)
            val port = config.httpPort
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), timeoutMs)
                }
                httpReachable = true
                val _ = verifiedParts.add("HTTP proxy reachable")
            } catch (e: IOException) {
                return ProxyTestResult.Failure(
                    message = "HTTP proxy ($host:$port) unreachable: ${e.message ?: e::class.simpleName}",
                    kind = ProxyTestFailureKind.HTTP_UNREACHABLE,
                    host = host,
                    port = port,
                    cause = e,
                )
            }
        }

        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        return ProxyTestResult.Success(
            summary = verifiedParts.joinToString(" · "),
            latencyMs = elapsedMs,
            socks5Verified = socks5Verified,
            httpReachable = httpReachable,
        )
    }
}

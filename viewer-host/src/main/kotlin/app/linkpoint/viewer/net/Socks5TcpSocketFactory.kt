package app.linkpoint.viewer.net

import app.linkpoint.core.net.Socks5Protocol
import app.linkpoint.core.net.Socks5ProxyEndpoint
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * [SocketFactory] that tunnels outbound TCP connections through an explicitly user-configured
 * RFC 1928 / RFC 1929 SOCKS5 proxy using `CMD_CONNECT` (`0x01`).
 *
 * Isolates SOCKS5 credentials per client instance without mutating the process-wide
 * `java.net.Authenticator`, and composes cleanly with OkHttp's TLS/SNI and certificate pinning.
 */
internal class Socks5TcpSocketFactory(
    private val proxyEndpoint: Socks5ProxyEndpoint,
) : SocketFactory() {

    override fun createSocket(): Socket = Socks5TunnelSocket(proxyEndpoint)

    override fun createSocket(host: String, port: Int): Socket = Socks5TunnelSocket(proxyEndpoint).apply {
        connect(InetSocketAddress.createUnresolved(host, port))
    }

    override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket = Socks5TunnelSocket(proxyEndpoint).apply {
        if (localHost != null || localPort > 0) {
            bind(InetSocketAddress(localHost, localPort))
        }
        connect(InetSocketAddress.createUnresolved(host, port))
    }

    override fun createSocket(host: InetAddress, port: Int): Socket = Socks5TunnelSocket(proxyEndpoint).apply {
        connect(InetSocketAddress(host, port))
    }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket = Socks5TunnelSocket(proxyEndpoint).apply {
        if (localAddress != null || localPort > 0) {
            bind(InetSocketAddress(localAddress, localPort))
        }
        connect(InetSocketAddress(address, port))
    }

    override fun equals(other: Any?): Boolean = other is Socks5TcpSocketFactory && proxyEndpoint == other.proxyEndpoint

    override fun hashCode(): Int = proxyEndpoint.hashCode()

    private class Socks5TunnelSocket(
        private val proxyEndpoint: Socks5ProxyEndpoint,
    ) : Socket() {
        override fun connect(endpoint: SocketAddress) {
            connect(endpoint, 0)
        }

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val target = endpoint as? InetSocketAddress
                ?: throw IOException("SOCKS5 tunnel requires InetSocketAddress, got ${endpoint::class.simpleName}")
            val connectTimeout = if (timeout > 0) timeout else Socks5Protocol.DEFAULT_HANDSHAKE_TIMEOUT_MS
            try {
                super.connect(InetSocketAddress(proxyEndpoint.host, proxyEndpoint.port), connectTimeout)
                val previousSoTimeout = soTimeout
                soTimeout = connectTimeout
                Socks5Protocol.negotiateAuth(this, proxyEndpoint)
                val _ = Socks5Protocol.sendConnect(
                    socket = this,
                    targetHost = target.hostString,
                    targetAddress = target.address,
                    targetPort = target.port,
                )
                soTimeout = previousSoTimeout
            } catch (t: Throwable) {
                val _ = runCatching { close() }
                if (t is IOException) throw t
                throw IOException("SOCKS5 TCP CONNECT failed: ${t.message}", t)
            }
        }
    }
}

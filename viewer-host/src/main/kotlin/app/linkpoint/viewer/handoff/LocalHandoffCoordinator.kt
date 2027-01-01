package app.linkpoint.viewer.handoff

import android.annotation.SuppressLint
import android.util.Log
import app.linkpoint.core.mcp.McpSelfSignedTls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class ResolvedLocalHandoffEndpoint(
    val host: InetAddress,
    val port: Int,
)

/**
 * Pluggable LAN service discovery interface (backed by Android [android.net.nsd.NsdManager]
 * on device and fakes in JVM unit tests).
 */
interface LocalHandoffServiceDiscoverer {
    suspend fun discover(
        serviceType: String,
        serviceName: String,
        timeoutMs: Long,
    ): ResolvedLocalHandoffEndpoint?
}

sealed class LocalHandoffReleaseResult {
    data object Released : LocalHandoffReleaseResult()

    data object TimedOut : LocalHandoffReleaseResult()

    data object Skipped : LocalHandoffReleaseResult()

    data class Rejected(val reason: String) : LocalHandoffReleaseResult()

    data class Failed(val reason: String) : LocalHandoffReleaseResult()
}

/**
 * Receiving-device coordinator that discovers the source Linkpoint instance over local mDNS/NSD,
 * validates that the resolved host is on a private RFC 1918 LAN, transmits the single-use handoff
 * nonce over pinned TLS 1.2/1.3, and awaits graceful logout acknowledgment within strict timeout
 * bounds before target login proceeds.
 */
class LocalHandoffCoordinator(
    private val discoverer: LocalHandoffServiceDiscoverer,
    private val discoveryTimeoutMs: Long = DEFAULT_DISCOVERY_TIMEOUT_MS,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val releaseAckTimeoutMs: Int = DEFAULT_RELEASE_ACK_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val allowLoopback: Boolean = false,
) {
    suspend fun requestSessionRelease(
        serviceId: String?,
        nonce: String?,
        certPin: String?,
    ): LocalHandoffReleaseResult {
        val cleanServiceId = serviceId?.trim().orEmpty()
        val cleanNonce = nonce?.trim().orEmpty()
        val cleanCertPin = certPin?.trim().orEmpty()
        if (cleanServiceId.isEmpty() || cleanNonce.isEmpty() || cleanCertPin.isEmpty()) {
            return LocalHandoffReleaseResult.Skipped
        }

        val endpoint = withTimeoutOrNull(discoveryTimeoutMs) {
            discoverer.discover(
                serviceType = LocalHandoffSourceServer.SERVICE_TYPE,
                serviceName = cleanServiceId,
                timeoutMs = discoveryTimeoutMs,
            )
        } ?: return LocalHandoffReleaseResult.TimedOut

        if (!LocalHandoffSourceServer.isAllowedAddress(endpoint.host, allowLoopback)) {
            return LocalHandoffReleaseResult.Rejected(REJECT_REASON_NON_LAN_HOST)
        }

        return withContext(ioDispatcher) {
            sendReleaseRequest(endpoint, cleanServiceId, cleanNonce, cleanCertPin)
        }
    }

    // Lint: pinned manager rejects unless the leaf certificate is valid and its SHA-256
    // fingerprint matches the handoff certPin in constant time; no CA fallback.
    @SuppressLint("CustomX509TrustManager")
    private fun createPinnedSslContext(expectedCertPin: String): SSLContext {
        @SuppressLint("CustomX509TrustManager")
        val pinnedTrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?): Unit = throw CertificateException("Client certificates are not supported")

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Server presented an empty certificate chain")
                leaf.checkValidity()
                val actualPin = McpSelfSignedTls.sha256Fingerprint(leaf)
                if (!HandoffNonceUtil.constantTimeEquals(expectedCertPin, actualPin)) {
                    throw CertificateException("Server TLS certificate SHA-256 fingerprint mismatch")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(pinnedTrustManager), SecureRandom())
        }
    }

    private fun sendReleaseRequest(
        endpoint: ResolvedLocalHandoffEndpoint,
        serviceId: String,
        nonce: String,
        certPin: String,
    ): LocalHandoffReleaseResult {
        var socket: SSLSocket? = null
        return try {
            val sslContext = createPinnedSslContext(certPin)
            val tlsSocket = sslContext.socketFactory.createSocket() as SSLSocket
            socket = tlsSocket
            val allowedProtocols = tlsSocket.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }
            if (allowedProtocols.isNotEmpty()) {
                tlsSocket.enabledProtocols = allowedProtocols.toTypedArray()
            }
            tlsSocket.connect(InetSocketAddress(endpoint.host, endpoint.port), connectTimeoutMs)
            tlsSocket.soTimeout = releaseAckTimeoutMs
            tlsSocket.startHandshake()

            val out = tlsSocket.getOutputStream()
            val payload = "${LocalHandoffSourceServer.COMMAND_RELEASE} $serviceId $nonce\n"
            out.write(payload.toByteArray(Charsets.UTF_8))
            out.flush()

            val response = readBoundedLine(tlsSocket)
            when {
                response == LocalHandoffSourceServer.RESPONSE_OK_RELEASED ->
                    LocalHandoffReleaseResult.Released

                response.startsWith("ERR ") ->
                    LocalHandoffReleaseResult.Rejected(response.removePrefix("ERR ").trim())

                response.isEmpty() ->
                    LocalHandoffReleaseResult.Failed("Empty response from source device")

                else ->
                    LocalHandoffReleaseResult.Failed("Unexpected response: $response")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            LocalHandoffReleaseResult.TimedOut
        } catch (e: Exception) {
            val _ = runCatching {
                Log.w("LocalHandoff", "Local handoff release request failed (${e::class.java.simpleName}): ${e.message}", e)
            }
            LocalHandoffReleaseResult.Failed("Network error")
        } finally {
            val _ = runCatching { socket?.close() }
        }
    }

    private fun readBoundedLine(socket: Socket): String {
        val input = BufferedInputStream(socket.getInputStream())
        val out = ByteArrayOutputStream(128)
        while (out.size() < MAX_RESPONSE_LINE_BYTES) {
            val b = input.read()
            if (b == -1) break
            if (b == '\n'.code) break
            if (b == '\r'.code) continue
            out.write(b)
        }
        return out.toString(Charsets.UTF_8.name()).trim()
    }

    companion object {
        const val DEFAULT_DISCOVERY_TIMEOUT_MS = 3_000L
        const val DEFAULT_CONNECT_TIMEOUT_MS = 1_500
        const val DEFAULT_RELEASE_ACK_TIMEOUT_MS = 5_000
        const val MAX_RESPONSE_LINE_BYTES = LocalHandoffSourceServer.MAX_REQUEST_LINE_BYTES
        const val REJECT_REASON_NON_LAN_HOST = "NON_LAN_HOST"
    }
}

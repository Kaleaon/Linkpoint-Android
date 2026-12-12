package app.linkpoint.viewer.net

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.readBoundedBytes
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class OkHttpViewerHttpCapTest {

    private suspend inline fun <reified T : Throwable> assertThrowsSuspend(
        description: String,
        crossinline block: suspend () -> Unit,
    ): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw AssertionError("Expected ${T::class.java.simpleName} for $description, got ${t::class.java.name}: ${t.message}", t)
        }
        fail("Expected ${T::class.java.simpleName} for $description, but call succeeded")
        throw AssertionError("Unreachable")
    }

    @Test
    fun readBoundedBytesRejectsOversizedDeclaredLengthWithoutPreallocation() {
        val stream = ByteArrayInputStream(ByteArray(128 * 1024))
        try {
            readBoundedBytes(stream, declaredLength = 100L * 1024 * 1024, maxBytes = 64 * 1024)
            fail("Expected IOException for declaredLength > maxBytes")
        } catch (_: IOException) {
            // expected
        }
    }

    @Test
    fun okHttpViewerHttpEnforces200And500ResponseCaps() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/ok-fixed") { ex ->
                val payload = ByteArray(40 * 1024) { 0x41 }
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.createContext("/ok-chunked") { ex ->
                val payload = ByteArray(40 * 1024) { 0x42 }
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.use { it.write(payload) }
            }
            server.createContext("/err-big") { ex ->
                val payload = ByteArray(80 * 1024) { 0x45 }
                ex.sendResponseHeaders(500, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.createContext("/err-small") { ex ->
                val payload = "server error".toByteArray()
                ex.sendResponseHeaders(500, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.start()

            val base = "http://127.0.0.1:${server.address.port}"
            val http = OkHttpViewerHttp(endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)

            // Within cap succeeds
            val okRes = http.get("$base/ok-fixed", maxResponseBytes = 40 * 1024)
            assertEquals(200, okRes.status)
            assertEquals(40 * 1024, okRes.body.size)

            // Fixed Content-Length exceeding maxResponseBytes throws IOException
            assertThrowsSuspend<IOException>("OkHttp fixed 200 > maxResponseBytes") {
                http.get("$base/ok-fixed", maxResponseBytes = 32 * 1024)
            }

            // Chunked 200 exceeding maxResponseBytes throws IOException
            assertThrowsSuspend<IOException>("OkHttp chunked 200 > maxResponseBytes") {
                http.get("$base/ok-chunked", maxResponseBytes = 32 * 1024)
            }

            // HTTP 500 exceeding 64 KiB throws IOException even with 16 MiB cap
            assertThrowsSuspend<IOException>("OkHttp 500 > 64 KiB") {
                http.get("$base/err-big", maxResponseBytes = Http.DEFAULT_MAX_RESPONSE_BYTES)
            }

            // HTTP 500 within 64 KiB succeeds
            val errRes = http.get("$base/err-small", maxResponseBytes = Http.DEFAULT_MAX_RESPONSE_BYTES)
            assertEquals(500, errRes.status)
            assertEquals("server error", errRes.text)
        } finally {
            server.stop(0)
        }
    }
}

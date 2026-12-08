package dev.vigil.os.cloudai

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real-HTTP tests for the second-opinion provider path. The provider speaks
 * to an actual local HTTP server, so status-code handling, header handling
 * and JSON parsing are all exercised end to end — no mocking of the layer
 * under test.
 */
class HttpProviderTest {

    private var server: HttpServer? = null

    @After
    fun tearDown() {
        server?.stop(0)
    }

    /** Starts a local HTTPS-less server returning [status] with [body]. */
    private fun startServer(status: Int, body: String): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server = s
        s.createContext("/v1/chat/completions") { exchange ->
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(status, if (status == 204) -1 else bytes.size.toLong())
            if (status != 204) exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        s.start()
        return "http://127.0.0.1:${s.address.port}"
    }

    private fun chatCompletion(content: String): String = """
        {"choices":[{"message":{"role":"assistant","content":${kotlinx.serialization.json.JsonPrimitive(content).toString()}}}]}
    """.trimIndent()

    @Test
    fun `parses a successful structured response`() = runBlocking {
        val payload = CloudAnalysisResponse(
            signals = listOf(CloudSignal("urgency", "Creates urgency", 0.9, 0.8, "The message pressures the reader.")),
            confidence = 0.85,
            rationale = "Phishing indicators present.",
        )
        val json = Json { encodeDefaults = true }
        val url = startServer(200, chatCompletion(json.encodeToString(payload)))
        val provider = HttpCloudAiProvider(
            runtimeConfig = CloudRuntimeConfig(url, "test-key", "test-model"),
            connectTimeoutMs = 2_000,
            readTimeoutMs = 3_000,
        )
        val response = provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
        assertEquals(1, response.signals.size)
        assertEquals("urgency", response.signals.first().id)
        assertEquals("Phishing indicators present.", response.rationale)
    }

    @Test
    fun `sends bearer authorization header`() = runBlocking {
        var authHeader: String? = null
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server = s
        s.createContext("/v1/chat/completions") { exchange ->
            authHeader = exchange.requestHeaders.getFirst("Authorization")
            val bytes = chatCompletion("""{"signals":[],"confidence":0.5,"rationale":"ok"}""").toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        s.start()
        val url = "http://127.0.0.1:${s.address.port}"
        val provider = HttpCloudAiProvider(runtimeConfig = CloudRuntimeConfig(url, "secret-key", "m"))
        provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
        assertEquals("Bearer secret-key", authHeader)
    }

    @Test
    fun `http 401 maps to AUTH_FAILED`() = runBlocking {
        val url = startServer(401, """{"error":{"message":"bad key"}}""")
        val provider = HttpCloudAiProvider(runtimeConfig = CloudRuntimeConfig(url, "bad", "m"))
        try {
            provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
            fail("expected CloudAiException")
        } catch (e: CloudAiException) {
            assertEquals(CloudFailureKind.AUTH_FAILED, e.kind)
        }
    }

    @Test
    fun `http 429 maps to REQUEST_REJECTED`() = runBlocking {
        val url = startServer(429, """{"error":{"message":"rate limited"}}""")
        val provider = HttpCloudAiProvider(runtimeConfig = CloudRuntimeConfig(url, "k", "m"))
        try {
            provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
            fail("expected CloudAiException")
        } catch (e: CloudAiException) {
            assertEquals(CloudFailureKind.REQUEST_REJECTED, e.kind)
        }
    }

    @Test
    fun `non-json body maps to MALFORMED_RESPONSE`() = runBlocking {
        val url = startServer(200, "<html>gateway error</html>")
        val provider = HttpCloudAiProvider(runtimeConfig = CloudRuntimeConfig(url, "k", "m"))
        try {
            provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
            fail("expected CloudAiException")
        } catch (e: CloudAiException) {
            assertEquals(CloudFailureKind.MALFORMED_RESPONSE, e.kind)
        }
    }

    @Test
    fun `model prose around json still parses`() = runBlocking {
        val url = startServer(
            200,
            chatCompletion("Sure! Here is my analysis: {\"signals\":[{\"id\":\"a\",\"label\":\"A\",\"weight\":0.5,\"confidence\":0.5}],\"confidence\":0.6,\"rationale\":\"fine\"}"),
        )
        val provider = HttpCloudAiProvider(runtimeConfig = CloudRuntimeConfig(url, "k", "m"))
        val response = provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
        assertEquals("a", response.signals.single().id)
    }

    @Test
    fun `unreachable port maps to NETWORK`() = runBlocking {
        // Port 1 on loopback is reserved and refuses connections.
        val provider = HttpCloudAiProvider(
            runtimeConfig = CloudRuntimeConfig("http://127.0.0.1:1", "k", "m"),
            connectTimeoutMs = 500,
            readTimeoutMs = 500,
        )
        try {
            provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
            fail("expected CloudAiException")
        } catch (e: CloudAiException) {
            assertEquals(CloudFailureKind.NETWORK, e.kind)
        }
    }

    @Test
    fun `cleartext non-loopback endpoints are rejected before connecting`() = runBlocking {
        // HTTPS-only policy: http:// to a routable address is refused without
        // any network I/O (the check happens before the socket is opened).
        val provider = HttpCloudAiProvider(
            runtimeConfig = CloudRuntimeConfig("http://example.invalid", "k", "m"),
            connectTimeoutMs = 500,
            readTimeoutMs = 500,
        )
        try {
            provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
            fail("expected CloudAiException for non-HTTPS endpoint")
        } catch (e: CloudAiException) {
            assertEquals(CloudFailureKind.REQUEST_REJECTED, e.kind)
        }
    }

    @Test
    fun `unconfigured provider reports NOT_CONFIGURED`() = runBlocking {
        val provider = HttpCloudAiProvider()
        assertTrue(!provider.isConfigured)
        try {
            provider.analyze(CloudAnalysisPayload("r1", "MESSAGING", "t", "x"))
            fail("expected CloudAiException")
        } catch (e: CloudAiException) {
            assertEquals(CloudFailureKind.NOT_CONFIGURED, e.kind)
        }
    }
}

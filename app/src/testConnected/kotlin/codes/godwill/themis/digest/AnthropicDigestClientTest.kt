package codes.godwill.themis.digest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.digest.DigestPrompt
import codes.godwill.themis.digest.net.AnthropicDigestClient
import codes.godwill.themis.digest.net.HttpResponse
import codes.godwill.themis.digest.net.HttpTransport
import codes.godwill.themis.digest.net.HttpsTransport
import codes.godwill.themis.digest.net.MessagesRequest
import codes.godwill.themis.digest.net.TransportFailure
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Messages API request and the client's handling of every answer, over an injected
 * transport: no test opens a socket. Robolectric supplies org.json.
 */
@RunWith(AndroidJUnit4::class)
class AnthropicDigestClientTest {

    private val key = ApiKey("sk-ant-api03-TESTKEY0000000000000000000000000000")

    /** Answers with [responses] in turn (the last one repeats), recording each request. */
    private class FakeTransport(vararg responses: () -> HttpResponse) : HttpTransport {
        private val queue = responses.toMutableList()
        val calls = mutableListOf<Triple<String, Map<String, String>, ByteArray>>()
        override fun post(url: String, headers: Map<String, String>, body: ByteArray): HttpResponse {
            calls += Triple(url, headers, body)
            val next = if (queue.size > 1) queue.removeAt(0) else queue.first()
            return next()
        }
    }

    private fun ok(text: String, stop: String = "end_turn") = HttpResponse(
        200, emptyMap(),
        """{"id":"msg_test","type":"message","role":"assistant","content":[{"type":"thinking","thinking":"","signature":"c2ln"},""" +
            """{"type":"text","text":${JSONObject.quote(text)}}],"stop_reason":"$stop","usage":{"input_tokens":1800,"output_tokens":240}}""",
    )

    private fun error(status: Int, type: String, headers: Map<String, String> = emptyMap(), code: String? = null) = HttpResponse(
        status, headers,
        """{"type":"error","error":{"type":"$type","message":"made-up"${code?.let { ""","details":{"error_code":"$it"}""" } ?: ""}}}""",
    )

    private fun client(transport: FakeTransport, pauses: MutableList<Long> = mutableListOf()) =
        AnthropicDigestClient(transport) { pauses += it }

    @Test fun `the request body is exactly the documented Messages API shape`() {
        val payload = DigestTestData.payload()
        val body = MessagesRequest.body(payload, DigestModel.HAIKU)
        val expected = "{" +
            "\"model\":\"claude-haiku-5-5\"," +
            "\"max_tokens\":2048," +
            "\"system\":" + JSONObject.quote(DigestPrompt.SYSTEM) + "," +
            "\"messages\":[{\"role\":\"user\",\"content\":" + JSONObject.quote(DigestPrompt.userMessage(payload)) + "}]," +
            "\"output_config\":{\"effort\":\"low\",\"format\":{\"type\":\"json_schema\",\"schema\":" +
            "{\"type\":\"object\",\"properties\":{\"observations\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}}}," +
            "\"required\":[\"observations\"],\"additionalProperties\":false}}}" +
            "}"
        // JSONObject.quote escapes "/" as "\/", which the core renderer does not; both are the same JSON string.
        assertEquals(JSONObject(expected).toString(), JSONObject(body).toString())
        val parsed = JSONObject(body)
        assertEquals(setOf("model", "max_tokens", "system", "messages", "output_config"), parsed.keys().asSequence().toSet())
        assertEquals(DigestPrompt.userMessage(payload), parsed.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertTrue(DigestPrompt.userMessage(payload).endsWith(payload.toJson()), "the payload goes out exactly as previewed")
        // No sampling parameters: API version 2026-10-21 refuses them.
        for (banned in listOf("temperature", "top_p", "top_k", "stream", "thinking")) assertTrue(!parsed.has(banned), banned)
    }

    @Test fun `each model is sent under its exact ID`() {
        val payload = DigestTestData.payload()
        assertEquals(
            listOf("claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"),
            DigestModel.entries.map { JSONObject(MessagesRequest.body(payload, it)).getString("model") },
        )
        assertEquals(DigestModel.HAIKU, DigestModel.DEFAULT)
    }

    @Test fun `the request goes to the Messages API with the version and key headers, and the body unchanged`() = runBlocking {
        val transport = FakeTransport({ ok("""{"observations":["Spending rose."]}""") })
        val body = MessagesRequest.body(DigestTestData.payload(), DigestModel.HAIKU)
        val result = client(transport).send(body, key)
        assertIs<DigestCallResult.Reply>(result)
        assertEquals(1, transport.calls.size)
        val (url, headers, sent) = transport.calls.single()
        assertEquals("https://api.anthropic.com/v1/messages", url)
        assertEquals(
            mapOf(
                "content-type" to "application/json",
                "accept" to "application/json",
                "anthropic-version" to "2026-10-21",
                "user-agent" to "Themis",
                "accept-encoding" to "identity",
                "x-api-key" to key.value,
            ),
            headers,
        )
        assertTrue(headers.values.none { it.contains("Dalvik") || it.contains("Android") }, "no header names the phone")
        assertContentEquals(body.toByteArray(Charsets.UTF_8), sent)
    }

    @Test fun `a reply's text blocks are returned and its thinking blocks skipped, with the token counts`() = runBlocking {
        val result = client(FakeTransport({ ok("""{"observations":["One."]}""") })).send("{}", key)
        result as DigestCallResult.Reply
        assertEquals("""{"observations":["One."]}""", result.text)
        assertEquals(1800L, result.inputTokens)
        assertEquals(240L, result.outputTokens)
        assertEquals("Reply(hidden)", result.toString())
    }

    @Test fun `a reply cut at the token cap, a refusal and an unreadable body are not passed on`() = runBlocking {
        assertEquals(DigestCallResult.Failed(DigestProblem.CUT_SHORT), client(FakeTransport({ ok("{\"observ", "max_tokens") })).send("{}", key))
        assertEquals(DigestCallResult.Failed(DigestProblem.DECLINED), client(FakeTransport({ ok("", "refusal") })).send("{}", key))
        assertEquals(DigestCallResult.Failed(DigestProblem.BAD_RESPONSE), client(FakeTransport({ HttpResponse(200, emptyMap(), "<html>") })).send("{}", key))
        assertEquals(
            DigestCallResult.Failed(DigestProblem.BAD_RESPONSE),
            client(FakeTransport({ HttpResponse(200, emptyMap(), """{"content":[],"stop_reason":"end_turn"}""") })).send("{}", key),
        )
    }

    @Test fun `every error status maps to its problem, and none of them is retried`() = runBlocking {
        val cases = listOf(
            error(400, "invalid_request_error") to DigestProblem.REQUEST_REFUSED,
            error(401, "authentication_error") to DigestProblem.KEY_REJECTED,
            error(402, "billing_error") to DigestProblem.BILLING,
            error(403, "permission_error") to DigestProblem.NOT_PERMITTED,
            error(404, "not_found_error") to DigestProblem.MODEL_UNAVAILABLE,
            error(413, "request_too_large") to DigestProblem.REQUEST_REFUSED,
            error(429, "rate_limit_error", code = AnthropicDigestClient.SPEND_LIMIT_CODE) to DigestProblem.SPEND_LIMIT,
            error(429, "rate_limit_error") to DigestProblem.RATE_LIMITED,
            error(429, "rate_limit_error", mapOf("retry-after" to "600")) to DigestProblem.RATE_LIMITED,
        )
        for ((response, problem) in cases) {
            val transport = FakeTransport({ response })
            val pauses = mutableListOf<Long>()
            assertEquals(DigestCallResult.Failed(problem), client(transport, pauses).send("{}", key), "status ${response.status}")
            assertEquals(1, transport.calls.size, "status ${response.status} is not retried")
            assertTrue(pauses.isEmpty())
        }
    }

    @Test fun `a rate limit with a short retry-after is retried once, after that wait`() = runBlocking {
        val transport = FakeTransport({ error(429, "rate_limit_error", mapOf("retry-after" to "3")) })
        val pauses = mutableListOf<Long>()
        assertEquals(DigestCallResult.Failed(DigestProblem.RATE_LIMITED), client(transport, pauses).send("{}", key))
        assertEquals(2, transport.calls.size)
        assertEquals(listOf(3_000L), pauses)
    }

    @Test fun `an overload or a server error is retried once, and a success on the retry is used`() = runBlocking {
        val overloaded = FakeTransport({ error(529, "overloaded_error") })
        val pauses = mutableListOf<Long>()
        assertEquals(DigestCallResult.Failed(DigestProblem.OVERLOADED), client(overloaded, pauses).send("{}", key))
        assertEquals(2, overloaded.calls.size)
        assertEquals(listOf(AnthropicDigestClient.DEFAULT_RETRY_MS), pauses)

        val recovers = FakeTransport({ error(500, "api_error") }, { ok("""{"observations":["Fine."]}""") })
        assertIs<DigestCallResult.Reply>(client(recovers).send("{}", key))
        assertEquals(2, recovers.calls.size)

        val serverOverloaded = FakeTransport({ error(503, "overloaded_error") })
        assertEquals(DigestCallResult.Failed(DigestProblem.OVERLOADED), client(serverOverloaded).send("{}", key))

        val server = FakeTransport({ error(502, "api_error", mapOf("retry-after" to "999")) })
        val waits = mutableListOf<Long>()
        assertEquals(DigestCallResult.Failed(DigestProblem.SERVER), client(server, waits).send("{}", key))
        assertEquals(listOf(AnthropicDigestClient.MAX_RETRY_MS), waits, "a long retry-after is capped, never waited out in full")
    }

    @Test fun `a timeout or a lost connection is reported at once, never retried`() = runBlocking {
        val timeout = FakeTransport({ throw TransportFailure(timedOut = true) })
        assertEquals(DigestCallResult.Failed(DigestProblem.TIMED_OUT), client(timeout).send("{}", key))
        assertEquals(1, timeout.calls.size)
        val offline = FakeTransport({ throw TransportFailure(timedOut = false) })
        assertEquals(DigestCallResult.Failed(DigestProblem.NO_CONNECTION), client(offline).send("{}", key))
        assertEquals(1, offline.calls.size)
    }

    @Test fun `the HTTPS transport refuses any address but the Messages API, before connecting`() {
        val transport = HttpsTransport()
        for (url in listOf(
            "http://api.anthropic.com/v1/messages",
            "https://example.com/v1/messages",
            "https://api.anthropic.com.example.com/v1/messages",
            "https://api.anthropic.com:8443/v1/messages",
        )) {
            assertFailsWith<IllegalArgumentException>(url) { transport.post(url, emptyMap(), ByteArray(0)) }
        }
    }

    @Test fun `a long response body is cut at the cap`() {
        val big = ByteArray(HttpsTransport.MAX_BODY_BYTES + 10_000) { 'a'.code.toByte() }
        assertEquals(HttpsTransport.MAX_BODY_BYTES, HttpsTransport.readCapped(big.inputStream()).length)
    }

    @Test fun `the transport's failures and responses print nothing they carry`() {
        assertNull(TransportFailure(true).cause)
        assertEquals("timed out", TransportFailure(true).message)
        assertEquals("HttpResponse(status=200, hidden)", HttpResponse(200, mapOf("x" to "y"), "secret body").toString())
        assertEquals("ApiKey(hidden)", key.toString())
    }

    @Test fun `a spend-limit 429 is never retried, even with a short retry-after`() = runBlocking {
        val transport = FakeTransport({ error(429, "rate_limit_error", mapOf("retry-after" to "1"), code = AnthropicDigestClient.SPEND_LIMIT_CODE) })
        val pauses = mutableListOf<Long>()
        assertEquals(DigestCallResult.Failed(DigestProblem.SPEND_LIMIT), client(transport, pauses).send("{}", key))
        assertEquals(1, transport.calls.size)
        assertTrue(pauses.isEmpty())
    }

    /** A connection that records every setting and answers [status] with [response]; it opens no socket. */
    private class FakeConnection(url: URL, private val status: Int, private val response: String, private val headers: Map<String?, List<String>> = emptyMap()) :
        HttpsURLConnection(url) {
        val properties = linkedMapOf<String, String>()
        val sent = ByteArrayOutputStream()
        var fixedLength = -1
        var disconnected = false
        override fun setRequestProperty(key: String, value: String) { properties[key] = value }
        override fun setFixedLengthStreamingMode(contentLength: Int) { fixedLength = contentLength }
        override fun getOutputStream(): OutputStream = sent
        override fun getResponseCode(): Int = status
        override fun getInputStream(): InputStream = ByteArrayInputStream(response.toByteArray())
        override fun getErrorStream(): InputStream = ByteArrayInputStream(response.toByteArray())
        override fun getHeaderFields(): Map<String?, List<String>> = headers
        override fun getCipherSuite(): String = "none"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
        override fun disconnect() { disconnected = true }
        override fun usingProxy(): Boolean = false
        override fun connect() = Unit
    }

    @Test fun `the HTTPS transport sets every connection setting before it sends`() {
        var opened: FakeConnection? = null
        val transport = HttpsTransport { url -> FakeConnection(url, 200, "{\"ok\":1}", mapOf("Retry-After" to listOf("3"))).also { opened = it } }
        val body = "{\"x\":1}".toByteArray()
        val response = transport.post(MessagesRequest.URL, MessagesRequest.headers(key.value), body)
        val c = opened!!
        assertEquals("POST", c.requestMethod)
        assertEquals(HttpsTransport.CONNECT_TIMEOUT_MS, c.connectTimeout)
        assertEquals(HttpsTransport.READ_TIMEOUT_MS, c.readTimeout)
        assertEquals(15_000, c.connectTimeout)
        assertEquals(60_000, c.readTimeout)
        assertEquals(false, c.instanceFollowRedirects, "a redirect is never followed")
        assertEquals(false, c.useCaches)
        assertEquals(true, c.doOutput)
        assertEquals(body.size, c.fixedLength)
        assertEquals(MessagesRequest.headers(key.value), c.properties)
        assertEquals("Themis", c.properties["user-agent"])
        assertContentEquals(body, c.sent.toByteArray())
        assertTrue(c.disconnected)
        assertEquals(200, response.status)
        assertEquals("{\"ok\":1}", response.body)
        assertEquals("3", response.headers["retry-after"])
    }

    @Test fun `a redirect is reported as a refusal, not followed`() = runBlocking {
        val transport = HttpsTransport { url -> FakeConnection(url, 307, "") }
        assertEquals(DigestCallResult.Failed(DigestProblem.REQUEST_REFUSED), AnthropicDigestClient(transport) {}.send("{}", key))
    }

    @Test fun `a deeply nested or wrongly typed reply body is unreadable, never a crash`() {
        val deep = "{\"content\":" + "[".repeat(100_000) + "]".repeat(100_000) + "}"
        assertEquals(DigestCallResult.Failed(DigestProblem.BAD_RESPONSE), AnthropicDigestClient.parseReply(deep))
        assertEquals(DigestCallResult.Failed(DigestProblem.BAD_RESPONSE), AnthropicDigestClient.parseReply("{\"content\":[1,2]}"))
        assertEquals(DigestCallResult.Failed(DigestProblem.BAD_RESPONSE), AnthropicDigestClient.parseReply("[]"))
        assertEquals(DigestProblem.SERVER, AnthropicDigestClient.problemOf(HttpResponse(500, emptyMap(), "{\"error\":" + "[".repeat(100_000))))
    }

    @Test fun `the screen lists every header that leaves the phone, with the key masked`() {
        val shown = MessagesRequest.shownHeaders(1234)
        assertEquals(
            listOf("content-type", "accept", "anthropic-version", "user-agent", "accept-encoding", "x-api-key", "host", "content-length", "connection"),
            shown.map { it.first },
        )
        assertEquals("Themis", shown.toMap()["user-agent"])
        assertEquals("1234", shown.toMap()["content-length"])
        assertEquals("api.anthropic.com", shown.toMap()["host"])
        val masked = shown.toMap().getValue("x-api-key")
        assertTrue(masked.startsWith("sk-ant-") && !masked.contains("TESTKEY"), masked)
        // Every header the client sends is on the screen, under the same name.
        assertTrue(shown.map { it.first }.containsAll(MessagesRequest.headers(key.value).keys))
    }

    @Test fun `Test key is one tiny request, never retried, and reads only the status`() = runBlocking {
        val transport = FakeTransport({ ok("x", stop = "max_tokens") })
        val c = client(transport)
        assertNull(c.check(key, "claude-haiku-5-5"))
        assertEquals(1, transport.calls.size)
        val (url, headers, body) = transport.calls.single()
        assertEquals(MessagesRequest.URL, url)
        assertEquals(key.value, headers[MessagesRequest.KEY_HEADER])
        assertEquals("""{"model":"claude-haiku-5-5","max_tokens":1,"messages":[{"role":"user","content":"Hi"}]}""", String(body, Charsets.UTF_8))
        val busy = FakeTransport({ error(529, "overloaded_error") })
        assertEquals(DigestProblem.OVERLOADED, client(busy).check(key, "claude-haiku-5-5"))
        assertEquals(1, busy.calls.size, "a test is never retried")
        assertEquals(DigestProblem.KEY_REJECTED, client(FakeTransport({ error(401, "authentication_error") })).check(key, "claude-haiku-5-5"))
        assertEquals(DigestProblem.TIMED_OUT, client(FakeTransport({ throw TransportFailure(timedOut = true) })).check(key, "claude-haiku-5-5"))
    }
}

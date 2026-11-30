package codes.godwill.themis.digest.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** One HTTP response: the status, the headers (names in lower case) and the body, cut at [HttpsTransport.MAX_BODY_BYTES]. */
class HttpResponse(val status: Int, val headers: Map<String, String>, val body: String) {
    override fun toString(): String = "HttpResponse(status=$status, hidden)"
}

/** Why no response came back. Carries no message, which could name a host or echo a request. */
class TransportFailure(val timedOut: Boolean) : IOException(if (timedOut) "timed out" else "no connection")

/** Posts one request and returns the response. Blocking; the client calls it off the main thread. Tests pass a fake. */
fun interface HttpTransport {
    /** Throws [TransportFailure] when no response arrives. */
    fun post(url: String, headers: Map<String, String>, body: ByteArray): HttpResponse
}

/**
 * The platform's own HTTPS stack (HttpsURLConnection), with no library and so no logger of any
 * kind. Refuses anything but https to [MessagesRequest.HOST]; the network security config also
 * trusts no certificate authority for any other host, so a connection elsewhere fails its TLS
 * handshake even if this check were removed. No redirects are followed and nothing is cached.
 */
class HttpsTransport(
    private val connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
    /** Opens the connection. Tests pass a fake [HttpsURLConnection] to check every setting; nothing else does. */
    private val open: (URL) -> HttpsURLConnection = { it.openConnection() as HttpsURLConnection },
) : HttpTransport {

    override fun post(url: String, headers: Map<String, String>, body: ByteArray): HttpResponse {
        val target = URL(url)
        require(target.protocol == "https" && target.host == MessagesRequest.HOST && target.port == -1) { "Only the Messages API may be called." }
        val connection = try {
            open(target)
        } catch (_: IOException) {
            throw TransportFailure(timedOut = false)
        }
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val text = stream?.use(::readCapped).orEmpty()
            val responseHeaders = connection.headerFields.orEmpty()
                .filterKeys { it != null }
                .mapKeys { it.key.lowercase() }
                .mapValues { it.value.orEmpty().joinToString(",") }
            return HttpResponse(status, responseHeaders, text)
        } catch (_: SocketTimeoutException) {
            throw TransportFailure(timedOut = true)
        } catch (_: IOException) {
            throw TransportFailure(timedOut = false)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        /** The longest a reply may take once connected. A short non-streaming reply comes in seconds. */
        const val READ_TIMEOUT_MS = 60_000
        const val MAX_BODY_BYTES = 256 * 1024

        /** The body as UTF-8, up to [MAX_BODY_BYTES]; anything longer is cut, which the parser then refuses. */
        internal fun readCapped(input: InputStream): String {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (out.size() < MAX_BODY_BYTES) {
                val n = input.read(buffer, 0, minOf(buffer.size, MAX_BODY_BYTES - out.size()))
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}

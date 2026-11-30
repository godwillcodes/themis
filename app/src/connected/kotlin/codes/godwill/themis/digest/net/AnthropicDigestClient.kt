package codes.godwill.themis.digest.net

import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestCallResult
import codes.godwill.themis.digest.DigestClient
import codes.godwill.themis.digest.DigestProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import org.json.JSONException
import org.json.JSONObject

/**
 * Sends a digest request to the Anthropic Messages API with raw HTTPS ([HttpsTransport]).
 *
 * The official Java SDK (com.anthropic:anthropic-java) is not used: its core ships its own HTTP
 * logger (core/http/LoggingHttpClient.kt), switched on by an environment variable or a client
 * option, which writes requests and responses to the standard error stream, and Android
 * forwards that stream to the system log. It also brings Jackson, kotlin-reflect, OkHttp and the
 * OpenTelemetry API. See the README's "Connected build" section.
 *
 * Errors are mapped from the status and the error type only; nothing the server says is shown.
 * At most one retry, after a pause, and only for a rate limit with a short retry-after, an
 * overload (529) or a server error (5xx). A spend-limit 429, a timeout and a lost connection are
 * never retried: the first request may have reached the model, and the owner pays per call.
 */
class AnthropicDigestClient(
    private val transport: HttpTransport = HttpsTransport(),
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : DigestClient {

    override val canSend: Boolean = true

    override suspend fun send(body: String, key: ApiKey): DigestCallResult {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = MessagesRequest.headers(key.value)
        var attempt = 0
        while (true) {
            attempt++
            val response = try {
                runInterruptible(Dispatchers.IO) { transport.post(MessagesRequest.URL, headers, bytes) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: TransportFailure) {
                return DigestCallResult.Failed(if (failure.timedOut) DigestProblem.TIMED_OUT else DigestProblem.NO_CONNECTION)
            } catch (_: Exception) {
                return DigestCallResult.Failed(DigestProblem.NO_CONNECTION)
            }
            if (response.status in 200..299) return parseReply(response.body)
            val problem = problemOf(response)
            val wait = retryDelayMs(response, problem)
            if (attempt >= MAX_ATTEMPTS || wait == null) return DigestCallResult.Failed(problem)
            pause(wait)
        }
    }

    /** One request, never retried: a test the owner can tap again. Only the status is read. */
    override suspend fun check(key: ApiKey, modelId: String): DigestProblem? {
        val response = try {
            runInterruptible(Dispatchers.IO) {
                transport.post(MessagesRequest.URL, MessagesRequest.headers(key.value), MessagesRequest.checkBody(modelId).toByteArray(Charsets.UTF_8))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: TransportFailure) {
            return if (failure.timedOut) DigestProblem.TIMED_OUT else DigestProblem.NO_CONNECTION
        } catch (_: Exception) {
            return DigestProblem.NO_CONNECTION
        }
        return if (response.status in 200..299) null else problemOf(response)
    }

    companion object {
        /** The first try and at most one retry. */
        const val MAX_ATTEMPTS = 2

        /** The pause before a retry when the server names none. */
        const val DEFAULT_RETRY_MS = 2_000L

        /** A rate limit asking for a longer wait than this is reported, not waited out. */
        const val MAX_RETRY_MS = 20_000L

        /** The problem a failed response stands for. */
        fun problemOf(response: HttpResponse): DigestProblem {
            val error = errorOf(response.body)
            return when (response.status) {
                400, 413, 422 -> DigestProblem.REQUEST_REFUSED
                401 -> DigestProblem.KEY_REJECTED
                402 -> DigestProblem.BILLING
                403 -> DigestProblem.NOT_PERMITTED
                404 -> DigestProblem.MODEL_UNAVAILABLE
                429 -> if (error.code == SPEND_LIMIT_CODE) DigestProblem.SPEND_LIMIT else DigestProblem.RATE_LIMITED
                529 -> DigestProblem.OVERLOADED
                in 500..599 -> if (error.type == "overloaded_error") DigestProblem.OVERLOADED else DigestProblem.SERVER
                else -> DigestProblem.REQUEST_REFUSED
            }
        }

        /** How long to wait before the one retry, or null when this failure is not retried. */
        fun retryDelayMs(response: HttpResponse, problem: DigestProblem): Long? = when (problem) {
            DigestProblem.RATE_LIMITED -> {
                // A spend cap comes without retry-after and retrying cannot help, so only a named, short wait is honoured.
                val seconds = response.headers["retry-after"]?.trim()?.toLongOrNull()
                seconds?.takeIf { it in 0..(MAX_RETRY_MS / 1000) }?.let { maxOf(it * 1000, 1_000L) }
            }
            DigestProblem.OVERLOADED, DigestProblem.SERVER -> {
                val seconds = response.headers["retry-after"]?.trim()?.toLongOrNull()
                (seconds?.times(1000) ?: DEFAULT_RETRY_MS).coerceIn(1_000L, MAX_RETRY_MS)
            }
            else -> null
        }

        /**
         * The reply's text blocks joined, or the reason there is no usable reply. Thinking blocks
         * are skipped. Never throws: anything it cannot read, however malformed, is [DigestProblem.BAD_RESPONSE].
         */
        fun parseReply(body: String): DigestCallResult = try {
            val root = JSONObject(body)
            when (root.optString("stop_reason")) {
                "refusal" -> DigestCallResult.Failed(DigestProblem.DECLINED)
                "max_tokens" -> DigestCallResult.Failed(DigestProblem.CUT_SHORT)
                else -> {
                    val content = root.getJSONArray("content")
                    val text = StringBuilder()
                    for (i in 0 until content.length()) {
                        val block = content.getJSONObject(i)
                        if (block.optString("type") == "text") text.append(block.getString("text"))
                    }
                    val usage = root.optJSONObject("usage")
                    if (text.isEmpty()) {
                        DigestCallResult.Failed(DigestProblem.BAD_RESPONSE)
                    } else {
                        DigestCallResult.Reply(
                            text.toString(),
                            usage?.optLong("input_tokens", -1)?.takeIf { it >= 0 },
                            usage?.optLong("output_tokens", -1)?.takeIf { it >= 0 },
                        )
                    }
                }
            }
        } catch (_: JSONException) {
            DigestCallResult.Failed(DigestProblem.BAD_RESPONSE)
        } catch (_: RuntimeException) {
            DigestCallResult.Failed(DigestProblem.BAD_RESPONSE)
        } catch (_: StackOverflowError) {
            // org.json parses nested arrays and objects recursively; a hostile reply nested deep enough overflows the stack.
            DigestCallResult.Failed(DigestProblem.BAD_RESPONSE)
        }

        private class ApiError(val type: String?, val code: String?)

        private fun errorOf(body: String): ApiError = try {
            val error = JSONObject(body).optJSONObject("error")
            ApiError(error?.optString("type")?.ifEmpty { null }, error?.optJSONObject("details")?.optString("error_code")?.ifEmpty { null })
        } catch (_: JSONException) {
            ApiError(null, null)
        } catch (_: RuntimeException) {
            ApiError(null, null)
        } catch (_: StackOverflowError) {
            ApiError(null, null)
        }

        /** The error code of a 429 that is the account's spend limit, not a passing rate limit. */
        const val SPEND_LIMIT_CODE = "enforced_spend_limit_reached"
    }
}

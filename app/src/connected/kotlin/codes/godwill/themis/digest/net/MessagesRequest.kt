package codes.godwill.themis.digest.net

import codes.godwill.themis.core.digest.DigestPayload
import codes.godwill.themis.core.digest.DigestPrompt
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.digest.DigestModel

/**
 * The Anthropic Messages API request for one digest, as the exact text that is shown on the
 * "what will be sent" screen and then sent. Built with the core's own JSON renderer, so the same
 * payload, model and settings always give the same bytes.
 *
 * - Non-streaming: the reply is a few short sentences.
 * - [MAX_TOKENS] leaves room for the model's own thinking (on by default on these models, and
 *   counted against the cap) as well as a reply of at most [codes.godwill.themis.core.digest.DigestReply.MAX_REPLY_CHARS]
 *   characters. A reply cut off at the cap is not shown.
 * - Effort "low": the job is to choose and phrase, not to reason at length, and the owner asked
 *   for the cheapest call. Thinking is left at the model's default (adaptive): Anthropic's
 *   guidance is to lower effort rather than turn thinking off, and Claude Opus 5.5 refuses a
 *   request that turns it off.
 * - Structured output: the reply is constrained to {"observations": [string, ...]}, the shape
 *   the reply checker accepts, so a well-behaved model never fails on form. The checker still
 *   checks everything.
 * - No temperature, top_p or top_k: API version [API_VERSION] refuses them.
 */
object MessagesRequest {
    const val HOST = "api.anthropic.com"
    const val URL = "https://$HOST/v1/messages"
    const val API_VERSION = "2026-10-21"
    const val MAX_TOKENS = 2048L
    const val EFFORT = "low"

    /** The JSON schema of the reply: one key, "observations", holding strings. */
    val REPLY_SCHEMA: JsonValue.Obj = Json.obj(
        "type" to Json.str("object"),
        "properties" to Json.obj(
            "observations" to Json.obj("type" to Json.str("array"), "items" to Json.obj("type" to Json.str("string"))),
        ),
        "required" to JsonValue.Arr(listOf(Json.str("observations"))),
        "additionalProperties" to JsonValue.Bool(false),
    )

    fun body(payload: DigestPayload, model: DigestModel): String = Json.render(
        Json.obj(
            "model" to Json.str(model.id),
            "max_tokens" to Json.num(MAX_TOKENS),
            "system" to Json.str(DigestPrompt.SYSTEM),
            "messages" to JsonValue.Arr(
                listOf(Json.obj("role" to Json.str("user"), "content" to Json.str(DigestPrompt.userMessage(payload)))),
            ),
            "output_config" to Json.obj(
                "effort" to Json.str(EFFORT),
                "format" to Json.obj("type" to Json.str("json_schema"), "schema" to REPLY_SCHEMA),
            ),
        ),
    )

    /** The "Test key" request's one word of input. It carries nothing of the owner's. */
    const val CHECK_TEXT = "Hi"

    /**
     * The "Test key" request: the smallest Messages request there is, one word in and at most one
     * token out. It proves the key, its workspace's access to [modelId] and the account's billing,
     * and is billed (a handful of tokens). Anthropic's own guidance uses such a max_tokens 1
     * request to read billed input; a reply cut at the cap still answers 200, which is all that is read.
     */
    fun checkBody(modelId: String): String = Json.render(
        Json.obj(
            "model" to Json.str(modelId),
            "max_tokens" to Json.num(1),
            "messages" to JsonValue.Arr(listOf(Json.obj("role" to Json.str("user"), "content" to Json.str(CHECK_TEXT)))),
        ),
    )

    /** Sent as the User-Agent instead of the platform's default, which names the phone's model and Android version. */
    const val USER_AGENT = "Themis"

    /** The header that carries the key. */
    const val KEY_HEADER = "x-api-key"

    /**
     * The headers of every call, the key's included. Never printed. The user agent is set so the
     * platform does not add its own ("Dalvik/..." with the phone's model), and accept-encoding is
     * identity so it does not add gzip either. Android's HTTP stack still adds host,
     * content-length and connection; [shownHeaders] lists those too.
     */
    fun headers(apiKey: String): Map<String, String> = linkedMapOf(
        "content-type" to "application/json",
        "accept" to "application/json",
        "anthropic-version" to API_VERSION,
        "user-agent" to USER_AGENT,
        "accept-encoding" to "identity",
        KEY_HEADER to apiKey,
    )

    /** Shown in place of the key on the "what will be sent" screen. Holds no character of it. */
    const val MASKED_KEY = "sk-ant-\u2026 (your saved key, not shown)"

    /**
     * Every header that leaves the phone with [bodyBytes] bytes of body, as the "what will be
     * sent" screen lists them: those of [headers] with the key masked, then the three Android's
     * HTTP stack adds itself.
     */
    fun shownHeaders(bodyBytes: Int): List<Pair<String, String>> =
        headers(MASKED_KEY).map { (name, value) -> name to value } +
            listOf("host" to HOST, "content-length" to bodyBytes.toString(), "connection" to "Keep-Alive")
}

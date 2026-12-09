package codes.godwill.themis.digest

/**
 * The models the owner may choose from, cheapest first. Prices are Anthropic's first-party API
 * rates in US dollars per million tokens, held as whole micro-dollars so no floating point is
 * used. Haiku 5.5's rate is the one for prompts of 100,000 tokens or fewer, which a digest
 * always is (a few thousand). Checked against Anthropic's published model table, November 2026.
 */
enum class DigestModel(
    val id: String,
    val displayName: String,
    val inputMicroUsdPerMillion: Long,
    val outputMicroUsdPerMillion: Long,
    /**
     * Reading a cached prompt prefix: a tenth of the input rate on Haiku 5.5, and $0.10 and $0.20
     * per million on Sonnet 5.5 and Opus 5.5. Writing one costs 1.25 times the input rate (the
     * five-minute cache). From Anthropic's prompt-caching pricing, checked December 2026.
     */
    val cacheReadMicroUsdPerMillion: Long,
    /**
     * A request whose prompt (input, cache writes and cache reads together) is longer than this
     * many tokens is priced at the long-prompt rates below, every part of it; null when the model
     * has one rate card. Haiku 5.5: $0.50 in and $2.50 out above 100,000 tokens.
     */
    val longPromptTokens: Long? = null,
    val longInputMicroUsdPerMillion: Long = inputMicroUsdPerMillion,
    val longOutputMicroUsdPerMillion: Long = outputMicroUsdPerMillion,
) {
    HAIKU("claude-haiku-5-5", "Claude Haiku 5.5", 100_000, 500_000, 10_000, longPromptTokens = 100_000, longInputMicroUsdPerMillion = 500_000, longOutputMicroUsdPerMillion = 2_500_000),
    SONNET("claude-sonnet-5-5", "Claude Sonnet 5.5", 2_000_000, 10_000_000, 100_000),
    OPUS("claude-opus-5-5", "Claude Opus 5.5", 4_000_000, 20_000_000, 200_000),
    ;

    /** Writing to the five-minute cache: 1.25 times the input rate, rounded up. */
    val cacheWriteMicroUsdPerMillion: Long get() = (inputMicroUsdPerMillion * 5 + 3) / 4

    companion object {
        /** The owner asked for the cheapest. */
        val DEFAULT = HAIKU

        fun byId(id: String?): DigestModel = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/**
 * The price of one call, computed in whole micro-dollars. Two figures:
 *
 * - The usual one ("about"): input tokens estimated at one for every [CHARS_PER_TOKEN]
 *   characters of the request, and the reply at [TYPICAL_OUTPUT_TOKENS].
 * - The most it can cost ("at most"), a true upper bound: input counted at one token for every
 *   UTF-8 byte of the request (a byte-level tokenizer never makes a token of less than one byte)
 *   plus [FRAMING_ALLOWANCE_TOKENS] for what the API adds around it, and the reply at the
 *   request's token cap, which the model's thinking counts against too.
 */
class CostEstimate(
    val characters: Int,
    val inputTokens: Long,
    val typicalMicroUsd: Long,
    val maxMicroUsd: Long,
    /** The input tokens [maxMicroUsd] is worked out from. */
    val maxInputTokens: Long = inputTokens,
) {
    companion object {
        const val CHARS_PER_TOKEN = 3
        const val TYPICAL_OUTPUT_TOKENS = 500L

        /** Room for the role markers, the system prompt framing and the output format the API wraps around the request. */
        const val FRAMING_ALLOWANCE_TOKENS = 1_000L

        fun of(body: String, model: DigestModel, maxOutputTokens: Long): CostEstimate =
            of(body.length, body.toByteArray(Charsets.UTF_8).size, model, maxOutputTokens)

        fun of(requestChars: Int, requestBytes: Int, model: DigestModel, maxOutputTokens: Long): CostEstimate {
            val input = (requestChars.toLong() + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN
            val maxInput = requestBytes.toLong() + FRAMING_ALLOWANCE_TOKENS
            fun cost(inTokens: Long, output: Long) = microUsd(inTokens, model.inputMicroUsdPerMillion) + microUsd(output, model.outputMicroUsdPerMillion)
            return CostEstimate(
                characters = requestChars,
                inputTokens = input,
                typicalMicroUsd = cost(input, minOf(TYPICAL_OUTPUT_TOKENS, maxOutputTokens)),
                maxMicroUsd = cost(maxInput, maxOutputTokens),
                maxInputTokens = maxInput,
            )
        }

        /** The cost of a call that used these tokens, from the reply's own usage figures. */
        fun actual(inputTokens: Long, outputTokens: Long, model: DigestModel): Long =
            microUsd(inputTokens, model.inputMicroUsdPerMillion) + microUsd(outputTokens, model.outputMicroUsdPerMillion)

        /**
         * One request, with the tokens written to and read from the prompt cache priced at their
         * own rates; a prompt past the model's long-prompt line is priced at its long rates (cache
         * reads a tenth of that input rate, writes 1.25 times). Price each request on its own: the
         * line is per request, not per answer.
         */
        fun actual(inputTokens: Long, outputTokens: Long, cacheWriteTokens: Long, cacheReadTokens: Long, model: DigestModel): Long {
            val line = model.longPromptTokens
            if (line == null || inputTokens + cacheWriteTokens + cacheReadTokens <= line) {
                return actual(inputTokens, outputTokens, model) + microUsd(cacheWriteTokens, model.cacheWriteMicroUsdPerMillion) +
                    microUsd(cacheReadTokens, model.cacheReadMicroUsdPerMillion)
            }
            val input = model.longInputMicroUsdPerMillion
            return microUsd(inputTokens, input) + microUsd(outputTokens, model.longOutputMicroUsdPerMillion) +
                microUsd(cacheWriteTokens, (input * 5 + 3) / 4) + microUsd(cacheReadTokens, input / 10)
        }

        /** [tokens] at [perMillion] micro-dollars per million tokens, rounded up. */
        internal fun microUsd(tokens: Long, perMillion: Long): Long {
            val product = Math.multiplyExact(tokens, perMillion)
            return (product + 999_999) / 1_000_000
        }

        /**
         * "$0.0012": whole micro-dollars rounded up to the next ten-thousandth of a dollar, so a
         * figure is never shown lower than it is. Below that, "under $0.0001".
         */
        fun formatUsd(microUsd: Long): String? {
            if (microUsd <= 0) return null
            val tenThousandths = (microUsd + 99) / 100
            val dollars = tenThousandths / 10_000
            val fraction = (tenThousandths % 10_000).toString().padStart(4, '0')
            return "\$$dollars.$fraction"
        }
    }
}

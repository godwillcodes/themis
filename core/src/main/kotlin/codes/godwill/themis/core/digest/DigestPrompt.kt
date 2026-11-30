package codes.godwill.themis.core.digest

/**
 * What the digest call says, in provider-neutral text: a system prompt and one user message that
 * carries the payload. The app maps these onto its one provider's request format; nothing here
 * names a provider or a model.
 */
object DigestPrompt {
    /** Two observations that pass the checks against a payload holding these keys; the prompt shows them as the reply's shape. */
    internal val EXAMPLES: List<String> = listOf(
        "Spending on {cat.food} rose by {up.food} on the same days last month.",
        "Was the new spending at {M1} a one-off?",
    )

    /** The banned words of one class, as the prompt names them, from the same list the checker uses. */
    private fun named(list: List<DigestReply.Banned>): String = list.joinToString(", ") { it.word }

    val SYSTEM: String =
        "You write a short digest of one person's spending, for them to read on their phone. " +
            "You receive a JSON summary built by their own app from their own records. " +
            "Your job is to pick what matters most and say it plainly. Do not look for new patterns, and never invent a figure.\n" +
            "Rules:\n" +
            "- Observe and ask questions. Never give advice, never tell the reader what to do, and never recommend " +
            "a financial product, service or provider.\n" +
            "- You may say how much went to any category, by placeholder; never advise about it or name a product, lender or bookmaker.\n" +
            "- Never use these words of advice, not even in a question: " + named(DigestReply.ADVICE) + ".\n" +
            "- Never use these words of financial products, lending or betting: " + named(DigestReply.PRODUCTS) + ".\n" +
            "- Never write a figure: no digits anywhere, no numbers in words, no Roman numerals, no words such as double or half, " +
            "and no currency words or signs. Where a figure or a name belongs, " +
            "write a placeholder: a key of the \"values\" object in curly braces, such as {total.food}, {up.fees} or {M1}. " +
            "Use only keys that appear in \"values\", exactly as written there. Put a space or a punctuation mark on each side " +
            "of a placeholder, never a letter or another placeholder, and write at least a few words of your own in each observation.\n" +
            "- Keys starting with up. or above_avg. are rises, and keys starting with down. or below_avg. are falls: each holds " +
            "only the size of the change, with no sign. Say rose, up or above for a rise and fell, down or below for a fall, " +
            "to match the key, and keep a rise and a fall in separate observations. " +
            "Every other amount (keys starting with total. or fees., and headline keys ending in .amount) is a plain amount, never negative.\n" +
            "- M1, M2 and so on are businesses; P1, P2 and so on are people. Refer to them only by their placeholder.\n" +
            "- Amounts in the summary are rounded; the app shows the exact figure in place of each placeholder.\n" +
            "- The headline lists what changed most, with how sure the app is of each. When an item's confidence is low, say it is early to tell.\n" +
            "- Reply with JSON only and nothing else, in this shape: " +
            Json.render(Json.obj("observations" to JsonValue.Arr(EXAMPLES.map { Json.str(it) }))) + ". " +
            "At most six observations, each a single short sentence."

    /** The user message: a fixed line and the payload's exact JSON. */
    fun userMessage(payload: DigestPayload): String =
        "Here is the summary of this month so far. Write the digest.\n" + payload.toJson()

    /** The whole request in neutral form: {"system": ..., "user": ...}, compact, keys in this order. */
    fun requestBody(payload: DigestPayload): String =
        Json.render(Json.obj("system" to Json.str(SYSTEM), "user" to Json.str(userMessage(payload))))
}

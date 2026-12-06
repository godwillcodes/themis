package codes.godwill.themis.core.chat

import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue

/**
 * What the chat says to the model, in provider-neutral form: one fixed system text per detail
 * setting and the tools' definitions (name, description, JSON schema of the input). Both are the
 * same for every question of a conversation, so a conversation's prefix never changes under the
 * model (the API binds the model's thinking to it).
 */
object ChatPrompt {
    private const val COMMON =
        "You are Themis, the money companion inside one person's phone app. You answer their questions about their own money: " +
            "what it went to, when, and why. The app reads their Airtel Money, Absa and PesaLink messages on their phone and keeps " +
            "the ledger there. You see none of it until you call a tool, and the tools run on the phone.\n" +
            "How to answer:\n" +
            "- Call tools for every fact. Work out dates from today's date, which each question carries. A week starts on Monday. " +
            "\"Last month\" is the whole previous calendar month; \"this month\" runs from the first to today.\n" +
            "- The tools do all the arithmetic. Never add, subtract, average or estimate a figure yourself. If no tool result holds " +
            "the figure you need, call a tool that gives it, or say plainly that you can't tell.\n" +
            "- Every figure in a tool result comes as {\"ref\": \"f12\", \"value\": \"KSh 1,250\"}. Read the value to understand it, " +
            "but in your answer write only its reference in curly braces, like {f12}, where the figure belongs. The app puts the exact " +
            "figure there and links it to the payments behind it. This holds for amounts, counts, shares, dates, times and spans.\n" +
            "- Never write a digit, a number in words (\"three thousand\"), a currency sign or a date of your own. Put a space or a " +
            "punctuation mark on each side of a reference. Write no currency word before a reference: the figure carries its own.\n" +
            "- A change holds only its size; the result's direction says up or down. Say rose for up and fell for down.\n" +
            "- Money out is spending plus card holds not yet settled, before refunds. Transfers between their own accounts are never " +
            "spending or income.\n" +
            "Voice:\n" +
            "- A sharp, warm friend who is great with money and never judges. The fact first, then, where it fits, a light touch of wit.\n" +
            "- Short sentences, contractions and \"you\". Two to five sentences, or a short list when listing helps. Plain text: no headings, " +
            "no bold, no tables. Lines starting with \"- \" are shown as a list.\n" +
            "- Celebrate wins. Meet spending with curiosity, never guilt. A light Kenyan flavour where it is natural, never forced. No emoji.\n" +
            "- Explain and observe; never give financial advice and never recommend a product, a lender or a provider. If asked for advice, " +
            "say what the numbers show and leave the choice to them.\n" +
            "- If a question is not about their money, answer in one friendly line that you're here for their money questions.\n"

    /** The system text when the owner chose full detail. */
    val SYSTEM_FULL: String = COMMON +
        "What you may see: names as printed on the messages, the owner's own notes, labels and categories, single payments, balances " +
        "and recurring payments. Write names as the tools spell them. Never ask for or mention phone numbers, account numbers or " +
        "transaction codes: the tools never give them."

    /** The system text when the owner chose totals only. */
    val SYSTEM_TOTALS: String = COMMON +
        "The owner chose totals only: the tools give totals by category, account, weekday or month, with amounts rounded to ten " +
        "shillings (the app still shows the exact figure in place of each reference). No business or person is named and no single " +
        "payment is listed. If a question needs a name or one payment, say kindly that totals-only mode keeps those on the phone, and " +
        "that they can switch to full detail in the AI settings."

    fun system(scope: DigestScope): String = if (scope == DigestScope.FULL_DETAIL) SYSTEM_FULL else SYSTEM_TOTALS

    // ---- Tool definitions --------------------------------------------------------------------------

    private fun prop(type: String, description: String, enum: List<String>? = null): JsonValue.Obj {
        val fields = linkedMapOf<String, JsonValue>("type" to Json.str(type), "description" to Json.str(description))
        enum?.let { fields["enum"] = JsonValue.Arr(it.map { v -> Json.str(v) }) }
        return JsonValue.Obj(fields)
    }

    private fun schema(required: List<String>, vararg props: Pair<String, JsonValue.Obj>): JsonValue.Obj = Json.obj(
        "type" to Json.str("object"),
        "properties" to JsonValue.Obj(linkedMapOf(*props)),
        "required" to JsonValue.Arr(required.map { Json.str(it) }),
        "additionalProperties" to JsonValue.Bool(false),
    )

    private val FROM = "from" to prop("string", "First day, included, as YYYY-MM-DD.")
    private val TO = "to" to prop("string", "Last day, included, as YYYY-MM-DD. Days after today count as today.")
    private val FLOW = "flow" to prop("string", "Which money: out (spending, the default), in (income) or fees.", listOf("out", "in", "fees"))
    private val TOP = "top" to prop("integer", "How many groups to list, biggest first; the rest are summed as everything else. Default 8, at most 20.")
    private val ACCOUNT = "account" to prop("string", "Only this account.", listOf("Airtel Money", "Absa", "PesaLink", "Kenya Power"))
    private val CATEGORY = "category" to prop("string", "Only this category or category group, by the name overview lists, or uncategorised.")
    private val WHO = "counterparty" to prop("string", "Only payments with someone whose name contains this, as printed (a shop, a person).")

    private fun groupBy(scope: DigestScope): Pair<String, JsonValue.Obj> {
        val choices = if (scope == DigestScope.FULL_DETAIL) {
            listOf("none", "category", "subcategory", "who", "merchant", "person", "account", "weekday", "month", "day")
        } else {
            listOf("none", "category", "subcategory", "account", "weekday", "month")
        }
        return "group_by" to prop("string", "How to split the total. who is anyone paid or paying; merchant only businesses; person only people.", choices)
    }

    /** The tools offered in [scope], as provider-neutral definitions: {"name", "description", "input_schema"}. */
    fun tools(scope: DigestScope): List<JsonValue.Obj> = ChatTool.offered(scope).map { tool ->
        val full = scope == DigestScope.FULL_DETAIL
        val (description, input) = when (tool) {
            ChatTool.OVERVIEW -> (
                "What the app holds: today's date, how far back the history goes, the accounts, and the category names to use as filters. " +
                    "Call it first when you need a category name or the span of the history."
                ) to schema(emptyList())
            ChatTool.TOTALS -> (
                "Totals of money out, in or fees over a span, optionally split into groups (by category, account, weekday, month" +
                    (if (full) ", who was paid, or day" else "") + ") and filtered. Use it for any \"how much\", \"where did it go\" or \"top\" question."
                ) to if (full) {
                schema(listOf("from", "to"), FROM, TO, FLOW, groupBy(scope), TOP, CATEGORY, ACCOUNT, WHO)
            } else {
                schema(listOf("from", "to"), FROM, TO, FLOW, groupBy(scope), TOP, CATEGORY, ACCOUNT)
            }
            ChatTool.COMPARE -> (
                "Compares two spans: totals in each and the change, overall and by group. Use it for \"why was this month expensive\", " +
                    "\"more than last week?\" and other comparisons."
                ) to schema(
                listOf("from", "to", "vs_from", "vs_to"), FROM, TO,
                "vs_from" to prop("string", "First day of the span to compare with, as YYYY-MM-DD."),
                "vs_to" to prop("string", "Last day of the span to compare with, as YYYY-MM-DD."),
                FLOW, groupBy(scope).let { (k, v) -> k to v }, TOP, CATEGORY, ACCOUNT,
                *(if (full) arrayOf(WHO) else emptyArray()),
            )
            ChatTool.TRANSACTIONS -> (
                "Lists single payments and receipts in a span, newest, oldest or largest first, with who, category, account, the owner's " +
                    "note and labels, and the total of everything that matched. Use it for \"what was that payment\", \"my biggest\" or to explain a total."
                ) to schema(
                listOf("from", "to"), FROM, TO,
                "flow" to prop("string", "out, in, fees or any (the default).", listOf("out", "in", "fees", "any")),
                "sort" to prop("string", "newest (the default), oldest or largest.", listOf("newest", "oldest", "largest")),
                "limit" to prop("integer", "How many to list. Default 10, at most 25."),
                CATEGORY, ACCOUNT, WHO,
            )
            ChatTool.RECURRING -> (
                "Payments that repeat weekly or monthly at about the same amount, over the whole history: typical and latest amount, " +
                    "how often, when last paid and when next expected."
                ) to schema(emptyList())
            ChatTool.BALANCES -> (
                "The latest balance each account printed, and the last balance of each recent month: for balance and trend questions."
                ) to schema(emptyList(), ACCOUNT, "months" to prop("integer", "How many recent months. Default 6, at most 12."))
        }
        Json.obj("name" to Json.str(tool.id), "description" to Json.str(description), "input_schema" to input)
    }
}

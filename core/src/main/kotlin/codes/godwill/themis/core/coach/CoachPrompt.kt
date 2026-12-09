package codes.godwill.themis.core.coach

import codes.godwill.themis.core.chat.ChatHistory
import codes.godwill.themis.core.chat.ChatPrompt
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue

/**
 * The daily coach's words to the model: a personal financial coach in the Themis voice, reading
 * the whole ledger (sent as the chat's cached block) and the day's numbers worked out by
 * [DailyCoach]. It never computes: every number it writes is a reference.
 */
object CoachPrompt {
    val SYSTEM: String = ChatPrompt.SYSTEM_FULL + """

THE DAILY COACH
This time you are not answering a question: you are the owner's personal financial coach, writing their daily reading. The owner asked for this: every evening and every morning you go through their spending and their whole history and tell them what is going on and how to do better.
The app has worked out the day's numbers for you; they are in the message, each with its reference. Use them, and the tools for anything else you want to look at (all read only here: change nothing).
Write it like this:
- First line: a headline of under 70 characters that says the one thing that matters most today, with the daily target if there is one ("Aim for {f3} a day to finish {f7} under"). It goes on the owner's notification, so it carries no number of your own: every amount in it is a reference.
- Then what happened: the day, the month so far against the target and against last month, what drove it, anything unusual.
- Then what it means, in a sentence or two.
- Then one to three concrete moves for tomorrow (in the morning: for today), each small and specific to their own spending: a category to hold back on, a repeat payment coming up, payments waiting for a category.
Keep it under 220 words. Warm, sharp and direct; never shaming, never preachy, no exclamation marks. If they are over, say so plainly and give the way back.
Coach on budgeting and spending only. Never recommend an investment, a savings or loan product, a lender, a bank or any other product, and never tell them to borrow.
Cite every amount by its reference exactly as given, in braces ({f12}), never as a number you typed. Arithmetic happens in the app: never add up, subtract or divide figures yourself; when you need a total or a difference, ask a tool for it and cite the reference it returns."""

    /** The first (and only) user message: what to write, and the day's numbers. */
    fun message(plan: CoachPlan, book: FigureBook, asOfMs: Long): JsonValue.Obj {
        val facts = DailyCoach.facts(plan, book)
        val ask = when (plan.kind) {
            CoachKind.EVENING -> "Write my evening review of today, and set me up for tomorrow."
            CoachKind.MORNING -> "Write my morning brief: how yesterday went, and what to aim for today."
        }
        val intro = ChatHistory.questionMessage(ask, asOfMs, emptyList(), DigestScope.FULL_DETAIL)
        val text = ((intro.fields["content"] as? JsonValue.Str)?.value ?: ask) +
            "\n\nThe day's numbers, worked out by the app (write the references, never the values):\n" + Json.render(facts)
        return Json.obj("role" to Json.str("user"), "content" to Json.str(text))
    }

    /** The question as the reading keeps it: "Evening review", shown above the answer in the chat. */
    fun question(plan: CoachPlan): String = when (plan.kind) {
        CoachKind.EVENING -> "Evening review, " + codes.godwill.themis.core.chat.ChatTools.dateText(plan.day)
        CoachKind.MORNING -> "Morning brief, " + codes.godwill.themis.core.chat.ChatTools.dateText(plan.day.plusDays(1))
    }
}

package codes.godwill.themis.chat.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import codes.godwill.themis.R
import codes.godwill.themis.chat.ChatProblem
import codes.godwill.themis.core.chat.ChatFigure
import codes.godwill.themis.core.chat.ChatTool
import codes.godwill.themis.core.chat.ChatValue
import codes.godwill.themis.core.chat.StarterSeed
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.displayName
import codes.godwill.themis.ui.model.UiMoney
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How a figure reads on screen and aloud. Amounts use the app's own money format, never the model's. */
internal object FigureText {
    /** The figure as shown: an amount in the app's format (no-break space, true minus), else its exact text. */
    fun shown(f: ChatFigure): String = when (val v = f.value) {
        is ChatValue.Amount -> MoneyFormat.format(money(v))
        else -> f.display
    }

    /** The figure as TalkBack says it: "one thousand two hundred shillings". */
    fun spoken(f: ChatFigure): String = when (val v = f.value) {
        is ChatValue.Amount -> SpokenMoney.amount(money(v))
        else -> f.display
    }

    /** A change is shown without its sign: the words around it say up or down. */
    fun money(v: ChatValue.Amount): UiMoney {
        val minor = if (v.unsigned) Math.abs(v.money.minorUnits) else v.money.minorUnits
        return UiMoney(minor, v.money.currency)
    }
}

/**
 * A figure's label as the owner reads it: names printed in capitals shown through [displayName]
 * ("NAIVAS WESTLANDS 2, money out" → "Naivas Westlands 2, money out"), first letter capital.
 */
internal fun labelText(raw: String): String = PRINTED_NAME.replace(raw) { displayName(it.value) }.replaceFirstChar { it.titlecase() }

/** A run of words printed in capitals ("JANE EXAMPLE", "NAIVAS WESTLANDS 2"), wherever it sits in a label. */
private val PRINTED_NAME = Regex("""(?<![\p{L}\p{N}])\p{Lu}[\p{Lu}\p{N}&'*./-]+(?:\s+[\p{Lu}\p{N}&'*./-]+)*(?![\p{L}\p{N}])""")

/** The first part of a label, for a chip: "Naivas Westlands 2", "Money out", "Change: total". */
internal fun shortLabel(raw: String): String = labelText(raw).substringBefore(", ").removeSuffix(": total")

/** "3 Nov", in Nairobi time, as every date in the app. */
internal fun shortDate(ms: Long): String = DigestPeriod.dateOf(ms).format(DateTimeFormatter.ofPattern("d MMM", Locale.UK))

/** "Tue 3 Nov 2026". */
internal fun longDate(ms: Long): String = DigestPeriod.dateOf(ms).format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK))

/** "Haiku 5.5": the model's name without the family, for tight places. */
internal fun shortModel(model: DigestModel): String = model.displayName.removePrefix("Claude ")

/** "$0.0021", or null for nothing. */
internal fun usd(microUsd: Long?): String? = microUsd?.let { CostEstimate.formatUsd(it) }

@Composable
internal fun starterText(seed: StarterSeed): String {
    val arg = seed.arg.orEmpty()
    return when (seed.kind) {
        StarterSeed.Kind.TOP_CATEGORY_THIS_MONTH -> stringResource(R.string.chat_starter_top_category, arg)
        StarterSeed.Kind.WHY_PRICIER -> stringResource(R.string.chat_starter_why_pricier, arg)
        StarterSeed.Kind.COMPARE_LAST_MONTH -> stringResource(R.string.chat_starter_compare, arg)
        StarterSeed.Kind.TOP_PERSON -> stringResource(R.string.chat_starter_top_person, arg)
        StarterSeed.Kind.BIGGEST_THIS_WEEK -> stringResource(R.string.chat_starter_biggest_week)
        StarterSeed.Kind.RECURRING -> stringResource(R.string.chat_starter_recurring)
        StarterSeed.Kind.BALANCE -> stringResource(R.string.chat_starter_balance, arg)
        StarterSeed.Kind.WHERE_THIS_MONTH -> stringResource(R.string.chat_starter_where)
        StarterSeed.Kind.LABEL_RIDES -> stringResource(R.string.ai_starter_rides, arg)
        StarterSeed.Kind.WHO_PAID_ME -> stringResource(R.string.ai_starter_payers)
        StarterSeed.Kind.WHERE_LAST_MONTH -> stringResource(R.string.ai_starter_where_month, arg)
        StarterSeed.Kind.LABEL_UNLABELLED -> stringResource(R.string.ai_starter_unlabelled)
    }
}

/** What the phone is doing for a tool the model called. */
internal fun stepText(tool: ChatTool): Int = when (tool) {
    ChatTool.OVERVIEW -> R.string.chat_step_overview
    ChatTool.TOTALS -> R.string.chat_step_totals
    ChatTool.COMPARE -> R.string.chat_step_compare
    ChatTool.TRANSACTIONS -> R.string.chat_step_transactions
    ChatTool.RECURRING -> R.string.chat_step_recurring
    ChatTool.BALANCES -> R.string.chat_step_balances
    ChatTool.SEARCH -> R.string.ai_step_search
    ChatTool.GET_ENTRY -> R.string.ai_step_entry
    ChatTool.INCOME_BY_PAYER -> R.string.ai_step_payers
    ChatTool.SPENDING_BY -> R.string.ai_step_spending
    ChatTool.SET_CATEGORY, ChatTool.SET_CATEGORY_FOR_ALL, ChatTool.CREATE_CATEGORY, ChatTool.ADD_NOTE, ChatTool.MARK_TRANSFER,
    ChatTool.MARK_NOT_TRANSFER, ChatTool.MARK_RIDE, ChatTool.SET_BALANCE, ChatTool.RENAME_COUNTERPARTY, ChatTool.DISMISS_REVIEW,
    -> R.string.ai_step_change
}

/** A problem's title and body. Fixed text only: nothing a server said is ever shown. */
internal fun problemText(p: ChatProblem): Pair<Int, Int> = when (p) {
    ChatProblem.NO_KEY -> R.string.chat_error_no_key_title to R.string.chat_error_no_key_body
    ChatProblem.KEY_UNREADABLE -> R.string.chat_error_key_unreadable_title to R.string.chat_error_key_unreadable_body
    ChatProblem.KEY_BUSY -> R.string.chat_error_key_busy_title to R.string.chat_error_key_busy_body
    ChatProblem.NO_DATA -> R.string.chat_error_no_data_title to R.string.chat_error_no_data_body
    ChatProblem.TOO_MANY_STEPS -> R.string.chat_error_too_many_steps_title to R.string.chat_error_too_many_steps_body
    ChatProblem.KEY_REJECTED -> R.string.chat_error_key_rejected_title to R.string.chat_error_key_rejected_body
    ChatProblem.NOT_PERMITTED -> R.string.chat_error_not_permitted_title to R.string.chat_error_not_permitted_body
    ChatProblem.BILLING -> R.string.chat_error_billing_title to R.string.chat_error_billing_body
    ChatProblem.SPEND_LIMIT -> R.string.chat_error_spend_limit_title to R.string.chat_error_spend_limit_body
    ChatProblem.RATE_LIMITED -> R.string.chat_error_rate_limited_title to R.string.chat_error_rate_limited_body
    ChatProblem.OVERLOADED -> R.string.chat_error_overloaded_title to R.string.chat_error_overloaded_body
    ChatProblem.SERVER -> R.string.chat_error_server_title to R.string.chat_error_server_body
    ChatProblem.MODEL_UNAVAILABLE -> R.string.chat_error_model_unavailable_title to R.string.chat_error_model_unavailable_body
    ChatProblem.REQUEST_REFUSED -> R.string.chat_error_refused_title to R.string.chat_error_refused_body
    ChatProblem.NO_CONNECTION -> R.string.chat_error_no_connection_title to R.string.chat_error_no_connection_body
    ChatProblem.TIMED_OUT -> R.string.chat_error_timed_out_title to R.string.chat_error_timed_out_body
    ChatProblem.CUT_SHORT -> R.string.chat_error_cut_short_title to R.string.chat_error_cut_short_body
    ChatProblem.STOPPED -> R.string.ai_error_stopped_title to R.string.ai_error_stopped_body
    ChatProblem.INTERRUPTED -> R.string.chat_error_interrupted_title to R.string.chat_error_interrupted_body
    ChatProblem.DECLINED -> R.string.chat_error_declined_title to R.string.chat_error_declined_body
    ChatProblem.BAD_RESPONSE, ChatProblem.NOT_KEPT -> R.string.chat_error_bad_response_title to R.string.chat_error_bad_response_body
}

/** Problems the owner fixes in AI settings rather than by asking again. */
internal fun ChatProblem.needsKeys(): Boolean = this in setOf(
    ChatProblem.NO_KEY, ChatProblem.KEY_UNREADABLE, ChatProblem.KEY_REJECTED, ChatProblem.NOT_PERMITTED, ChatProblem.MODEL_UNAVAILABLE,
)

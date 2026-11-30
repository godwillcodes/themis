package codes.godwill.themis.digest

import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.DigestPayload
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.DigestReply
import codes.godwill.themis.core.digest.DigestReplyResult
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import java.time.YearMonth

/**
 * What a digest is built from. [all] and [headline] are a month's insights (null for a day or a
 * week); [detail] and [period] are what full detail lists. Without [detail] only the totals-only
 * payload can be made.
 */
class DigestInputs(
    val all: AllInsights?,
    val headline: List<Insight>,
    val detail: DigestDetail? = null,
    val period: DigestPeriod? = null,
    /** "Now" for the payload; the insights' own moment when not given. */
    val asOfMs: Long? = null,
) {
    override fun toString(): String = "DigestInputs(hidden)"
}

/** The one path from inputs to a payload, and from a call's result to a kept digest, for the page and the morning worker alike. */
object DigestPipeline {
    /**
     * The payload in the owner's [scope], or null when there is nothing to describe: no entry in
     * the period and nothing in the headline. Full detail needs [DigestInputs.detail]; without it
     * the totals-only payload is made.
     */
    fun payloadOf(inputs: DigestInputs, scope: DigestScope): DigestPayload? {
        val detail = inputs.detail
        val period = inputs.period
        val all = inputs.all
        val payload = if (detail != null && period != null) {
            val asOf = inputs.asOfMs ?: all?.asOfMs ?: return null
            val cut = minOf(period.untilMs, asOf + 1)
            val any = detail.ledger.entries.any { it.occurredAtMs >= period.fromMs && it.occurredAtMs < cut }
            if (!any && inputs.headline.isEmpty()) return null
            DigestPayload.forPeriod(scope, period, asOf, detail, all, inputs.headline)
        } else {
            all ?: return null
            if (all.whereItGoes.total.total.minorUnits == 0L && inputs.headline.isEmpty()) return null
            val p = DigestPayload.build(all, inputs.headline)
            p
        }
        return payload.takeIf { it.placeholders.isNotEmpty() }
    }

    sealed interface Outcome {
        class Made(val digest: StoredDigest) : Outcome {
            override fun toString(): String = "Made(hidden)"
        }

        data class Failed(val failure: DigestFailure) : Outcome
    }

    /**
     * A call's result checked against [payload] and filled with the app's own figures. Never
     * throws: a reply that the checks or the filling cannot handle, however malformed or deep,
     * is a calm "the reply couldn't be read".
     */
    fun outcome(payload: DigestPayload, model: DigestModel, result: DigestCallResult, madeAtMs: Long, automatic: Boolean): Outcome = try {
        when (result) {
            is DigestCallResult.Failed -> Outcome.Failed(DigestFailure.Call(result.problem))
            is DigestCallResult.Reply -> when (val checked = DigestReply.validate(result.text, payload)) {
                is DigestReplyResult.Rejected -> Outcome.Failed(DigestFailure.Rejected(checked.reason))
                is DigestReplyResult.Accepted -> {
                    val cost = if (result.inputTokens != null && result.outputTokens != null) {
                        CostEstimate.actual(result.inputTokens, result.outputTokens, model)
                    } else {
                        null
                    }
                    Outcome.Made(
                        StoredDigest(
                            observations = checked.observations.map { DigestReply.fill(it, payload) },
                            madeAtMs = madeAtMs,
                            modelId = model.id,
                            month = monthOf(payload),
                            dropped = checked.dropped.size,
                            costMicroUsd = cost,
                            kind = payload.kind,
                            from = payload.period?.from?.toString(),
                            to = payload.period?.to?.toString(),
                            automatic = automatic,
                        ),
                    )
                }
            }
        }
    } catch (_: Exception) {
        Outcome.Failed(DigestFailure.Call(DigestProblem.BAD_RESPONSE))
    } catch (_: StackOverflowError) {
        Outcome.Failed(DigestFailure.Call(DigestProblem.BAD_RESPONSE))
    }

    private fun monthOf(payload: DigestPayload): String =
        payload.period?.let { YearMonth.from(it.to).toString() }
            ?: (payload.json.fields["month"] as? codes.godwill.themis.core.digest.JsonValue.Str)?.value.orEmpty()

    /** A call that failed this way says nothing about another key: worth offering the owner's other key. */
    val KEY_PROBLEMS: Set<DigestProblem> = setOf(DigestProblem.KEY_REJECTED, DigestProblem.BILLING, DigestProblem.SPEND_LIMIT, DigestProblem.NOT_PERMITTED)

    /** How many times a month each summary runs at most, for the cost estimate. */
    fun runsPerMonth(kind: SummaryKind): Int = when (kind) {
        SummaryKind.DAY -> 31
        SummaryKind.WEEK -> 5
        SummaryKind.MONTH, SummaryKind.MONTH_SO_FAR -> 1
    }
}

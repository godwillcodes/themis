package codes.godwill.themis.core.categories

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment

/** Which prompts the app has already sent. Kept on the phone with the owner's labels. */
data class PromptHistory(
    /** Merchants already asked about. Each is asked once. People are kept in [people]. */
    val counterparties: Set<CounterpartyId> = emptySet(),
    /** Entries already asked about, by current key or alias. */
    val entries: Set<TransactionKey> = emptySet(),
    /**
     * People already asked about, by person and direction: being asked about money to Jane does
     * not stop the app asking about money from her. Each is asked once, unless "ask each time".
     */
    val people: Set<PersonKey> = emptySet(),
) {
    override fun toString(): String =
        "PromptHistory(counterparties=${counterparties.size}, entries=${entries.size}, people=${people.size})"
}

/** Why the app does or does not ask "what was this for?" about an entry. */
enum class AskDecision(val asks: Boolean) {
    ASK(true),

    /**
     * Too new: a second message for the same payment may still arrive. Check again after the wait
     * ([PromptPlan.nextCheckAtMs]).
     */
    WAIT_FOR_SECOND_MESSAGE(false),

    /** A transfer, probable transfer, refund, hold or loan movement: never asked about. */
    NOT_SPENDING_OR_INCOME(false),

    /** Not a completed movement. */
    NOT_COMPLETED(false),

    /** The rules or the owner already gave it a category. */
    ALREADY_KNOWN(false),

    /** This entry was asked about before. */
    ALREADY_ASKED_ENTRY(false),

    /** This merchant, or this person in this direction, was asked about before; the entry waits in the unlabelled list. */
    ALREADY_ASKED_COUNTERPARTY(false),
}

/**
 * How long the app waits before asking, counted from when it first saw the entry's messages (see
 * [shouldAsk]).
 *
 * [settleWaitMs] defaults to the engine's match window, the longest a second message for the same
 * payment takes to arrive and be merged. [unnamedTillCapMs] is the longest an unnamed Airtel
 * Money till payment (only the generic "paid to Lipa Na M-Pesa" message, which names no merchant)
 * is held for its named half before the app asks with suggestions only.
 */
data class AskSettings(
    val settleWaitMs: Long = EngineSettings().matchWindowMs,
    val unnamedTillCapMs: Long = 2 * 60 * 60_000L,
)

/**
 * When the app first saw [entry]: the latest of [firstSeenAtMs] over its key and its aliases (the
 * newest message to join the entry is what may still be followed by another), and never earlier
 * than the entry's own time. When the app has recorded none of them, [LedgerEntry.occurredAtMs].
 */
fun seenAtMs(entry: LedgerEntry, firstSeenAtMs: (TransactionKey) -> Long?): Long {
    val seen = (listOf(entry.key) + entry.aliases.sortedBy { it.value }).mapNotNull(firstSeenAtMs).maxOrNull()
    return maxOf(entry.occurredAtMs, seen ?: entry.occurredAtMs)
}

/**
 * True for an Airtel Money till payment known only from the generic till message
 * (template airtel.till_generic), which prints no merchant: the named half has not been merged.
 * The ledger entry does not carry its templates, so the shape says it: that template is the only
 * Airtel Money payment with neither a name nor an account, and it buys no electricity.
 */
internal fun isUnnamedGenericTill(entry: LedgerEntry): Boolean =
    entry.account == Provider.AIRTEL_MONEY && entry.kind == EventKind.PAYMENT && entry.counterpartyName.isNullOrBlank() &&
        entry.accountReference.isNullOrBlank() && entry.energyWh == null

/** How long after [seenAtMs] [entry] is held before it may be asked about. */
private fun waitMs(entry: LedgerEntry, result: CategoryResult, settings: AskSettings): Long =
    if (result.counterparty == null && isUnnamedGenericTill(entry)) maxOf(settings.settleWaitMs, settings.unnamedTillCapMs)
    else settings.settleWaitMs

/**
 * Decides whether a new entry gets the "what was this for?" prompt. Pure: [nowMs] is passed in.
 *
 * Asked only when all hold: the entry is SPENDING or INCOME (never a transfer, probable transfer,
 * refund, hold or loan; fees are a line of their own and never prompt); it is completed; its
 * category came out null; this entry was not asked about before; the wait has passed; and its
 * merchant, or its person in this direction ([PersonKey]), was not asked about before, unless the
 * person is "ask each time" in this direction. An entry that names nobody is asked about on its own.
 *
 * The wait is counted from when the app first saw the entry ([seenAtMs]), not from the printed
 * time: a message can be delivered long after the payment, and its second half later still.
 * [firstSeenAtMs] is the time the app recorded when it first saw an entry key (the app records it
 * on the scan that first produces the key, and keeps it); when it returns null for the key and
 * every alias, the wait falls back to [LedgerEntry.occurredAtMs]. The wait is
 * [AskSettings.settleWaitMs]; for an unnamed generic till payment ([isUnnamedGenericTill]) it is
 * [AskSettings.unnamedTillCapMs], so the named half can arrive and name the merchant, after which
 * the app asks with suggestions only.
 *
 * Two-message payments: decide on the merged ledger entry only. The app calls this after the
 * ledger rebuild that follows a scan, never per SMS, so that a till payment announced by two
 * messages is one entry, asked about once and with the merchant's name. An entry still waiting is
 * checked again on a later rebuild.
 */
fun shouldAsk(
    entry: LedgerEntry,
    result: CategoryResult,
    memory: CategoryMemory,
    history: PromptHistory,
    nowMs: Long,
    firstSeenAtMs: (TransactionKey) -> Long?,
    settings: AskSettings = AskSettings(),
): AskDecision {
    if (entry.treatment != Treatment.SPENDING && entry.treatment != Treatment.INCOME) return AskDecision.NOT_SPENDING_OR_INCOME
    if (entry.status != EventStatus.COMPLETED) return AskDecision.NOT_COMPLETED
    if (result.category != null) return AskDecision.ALREADY_KNOWN
    if (entry.key in history.entries || entry.aliases.any { it in history.entries }) return AskDecision.ALREADY_ASKED_ENTRY
    if (nowMs - seenAtMs(entry, firstSeenAtMs) < waitMs(entry, result, settings)) return AskDecision.WAIT_FOR_SECOND_MESSAGE
    val counterparty = result.counterparty ?: return AskDecision.ASK
    if (counterparty.kind == CounterpartyKind.PERSON) {
        val known = history.people.map { it.person } + memory.knownPeople
        val key = PersonKey(counterparty.unifiedWith(known), MoneyDirection.of(entry))
        if (memory.people[key]?.mode == PersonMode.ASK_EACH_TIME) return AskDecision.ASK
        return if (key in history.people) AskDecision.ALREADY_ASKED_COUNTERPARTY else AskDecision.ASK
    }
    if (counterparty in history.counterparties) return AskDecision.ALREADY_ASKED_COUNTERPARTY
    return AskDecision.ASK
}

/** One prompt to send. Holds a counterparty, so [toString] hides it. */
data class Prompt(
    val entry: TransactionKey,
    val counterparty: CounterpartyId?,
    /** The three one-tap buttons, best first. */
    val suggestions: List<CategoryId>,
    /** True for a person seen for the first time in this direction: the answer also asks "always this?" or "ask each time". */
    val asksPersonMode: Boolean,
    /** For a person: the key to record in [PromptHistory.people] and to store the answer under. */
    val person: PersonKey? = null,
) {
    override fun toString(): String = "Prompt(entry=$entry, suggestions=$suggestions, asksPersonMode=$asksPersonMode)"
}

/** The prompts from one rebuild, and when to look again for entries still waiting. */
data class PromptPlan(val prompts: List<Prompt>, val nextCheckAtMs: Long?)

/**
 * Applies [shouldAsk] to a rebuilt ledger's entries, in time order, so that two new payments to
 * the same new merchant in one rebuild still give one prompt (for the earlier). The app records
 * each prompt it sends in [PromptHistory] before the next call: [Prompt.counterparty] in
 * [PromptHistory.counterparties] for a merchant, [Prompt.person] in [PromptHistory.people] for a
 * person. [firstSeenAtMs] is as for [shouldAsk].
 */
fun prompts(
    entries: List<LedgerEntry>,
    memory: CategoryMemory,
    history: PromptHistory,
    nowMs: Long,
    firstSeenAtMs: (TransactionKey) -> Long?,
    settings: AskSettings = AskSettings(),
): PromptPlan {
    val askedMerchants = history.counterparties.toMutableSet()
    val askedPeople = history.people.toMutableSet()
    val out = mutableListOf<Prompt>()
    var nextCheck: Long? = null
    for (entry in entries.sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })) {
        val result = categorise(entry, memory)
        val asked = history.copy(counterparties = askedMerchants, people = askedPeople)
        when (shouldAsk(entry, result, memory, asked, nowMs, firstSeenAtMs, settings)) {
            AskDecision.ASK -> {
                val person = result.counterparty?.takeIf { it.kind == CounterpartyKind.PERSON }
                    ?.let { PersonKey(it.unifiedWith(askedPeople.map { k -> k.person } + memory.knownPeople), MoneyDirection.of(entry)) }
                out += Prompt(entry.key, result.counterparty, result.suggestions, asksPersonMode = person != null && person !in memory.people, person)
                if (person != null) askedPeople += person else result.counterparty?.let { askedMerchants += it }
            }
            AskDecision.WAIT_FOR_SECOND_MESSAGE -> {
                val at = seenAtMs(entry, firstSeenAtMs) + waitMs(entry, result, settings)
                nextCheck = nextCheck?.let { minOf(it, at) } ?: at
            }
            else -> Unit
        }
    }
    return PromptPlan(out, nextCheck)
}

package codes.godwill.themis.core.places

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import kotlin.math.abs

/**
 * Where the phone was when a payment's text arrived: one location fix, kept on the phone only,
 * for the owner's own record (opt-in, off by default). Attached to the payment's message, so it
 * follows the payment through every rebuild of the ledger.
 *
 * For an export (the AI chat's full data, say), [PaymentPlaces.byEntry] gives it per entry. The
 * fields mean exactly:
 *  - [latitude], [longitude]: WGS84 degrees, as the phone's location service reported them;
 *  - [accuracyM]: the radius in metres the service is 68% sure the phone was within; null when
 *    it gave none;
 *  - [provider]: the Android provider that produced the fix ("gps", "fused" or "network");
 *  - [fixAtMs]: when the fix was taken (epoch ms);
 *  - [smsAtMs]: when the payment's text reached the phone (epoch ms);
 *  - [source]: how it was taken (see [PlaceSource]).
 * The arithmetic ([offsetMs]) is done here, never by a reader.
 */
data class PaymentPlace(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float?,
    val provider: String,
    val fixAtMs: Long,
    val smsAtMs: Long,
    val source: PlaceSource,
) {
    /** The fix's time less the text's: negative when the fix was taken before the text arrived. */
    val offsetMs: Long get() = fixAtMs - smsAtMs

    override fun toString(): String = "PaymentPlace(hidden)"
}

/** How a [PaymentPlace] was taken. */
enum class PlaceSource {
    /** A new fix, asked for the moment the text arrived. */
    FRESH,

    /** No new fix came in time; the phone's own last fix, taken shortly before, was used. */
    RECENT,

    /** Taken when the owner opened Themis a few minutes after the text, because the phone did not allow it in the background. */
    APP_OPEN,
}

/** A location fix waiting to be matched to the payment whose text set it off. */
data class PendingFix(
    val id: Long,
    /** When the app heard the text arrive (epoch ms). */
    val heardAtMs: Long,
)

/**
 * A stored message from an allowed sender that could be the text a fix was taken for: every such
 * message, whatever it became, so a fix taken for money in or a promotion pairs with that text and
 * never with an earlier payment. [out] says it belongs to a money-out entry; [located] that it has a place.
 * [sentAtMs] is when the network says the text was sent, and [printedAtMs] the payment's own exact
 * printed time; either shows a text that arrived long after the payment ([late]).
 */
data class PlaceCandidate(
    val messageKey: MessageKey,
    val receivedAtMs: Long,
    val out: Boolean = true,
    val located: Boolean = false,
    val sentAtMs: Long? = null,
    val printedAtMs: Long? = null,
)

/** Pure rules for places: which entries can have one, which fix goes to which message, and the place per entry. */
object PaymentPlaces {

    /**
     * Entry kinds that move money out of the owner's accounts: the payments a place is kept for.
     * Money coming in is not located (the owner was not paying).
     */
    val OUT_KINDS: Set<EventKind> = setOf(
        EventKind.SEND_TO_PERSON,
        EventKind.PAYMENT,
        EventKind.BUNDLE_PURCHASE,
        EventKind.AIRTIME_TOP_UP,
        EventKind.CARD_DEBIT,
        EventKind.ACCOUNT_DEBIT,
    )

    /**
     * How far a message's own arrival time may be from the moment the app heard a text arrive.
     * The phone stores the time first and broadcasts after, so the message is normally a little
     * earlier; a slow phone can store it a little later.
     */
    const val MATCH_BEFORE_MS = 2 * 60_000L
    const val MATCH_AFTER_MS = 30_000L

    /**
     * Pairs each fix with at most one message, and each message with at most one fix: the
     * closest in time within the window, earliest fix first. A fix with no candidate is left out.
     * The caller keeps a pair as a place only when its message is [PlaceCandidate.out] and not yet
     * [PlaceCandidate.located] ([keeps]); any other pair means the fix was for another text.
     */
    fun pair(fixes: List<PendingFix>, candidates: List<PlaceCandidate>): Map<Long, MessageKey> {
        val taken = HashSet<MessageKey>()
        val result = LinkedHashMap<Long, MessageKey>()
        for (fix in fixes.sortedWith(compareBy({ it.heardAtMs }, { it.id }))) {
            val best = candidates
                .filter { it.messageKey !in taken }
                .filter { it.receivedAtMs >= fix.heardAtMs - MATCH_BEFORE_MS && it.receivedAtMs <= fix.heardAtMs + MATCH_AFTER_MS }
                .minWithOrNull(compareBy<PlaceCandidate>({ abs(it.receivedAtMs - fix.heardAtMs) }, { it.messageKey.value }))
                ?: continue
            taken += best.messageKey
            result[fix.id] = best.messageKey
        }
        return result
    }

    /**
     * The most a payment's text may arrive after it was sent and still be located: the phone was
     * where it is now only if the text came promptly. A text held up by the network, or delivered
     * in a batch when the phone came back on, arrives somewhere else. On the owner's phone almost
     * every alert arrives within a minute of being sent (research probe p9: counts only).
     */
    const val LATE_SENT_MS = 5 * 60_000L

    /**
     * The same for the payment's own printed time, which is to the minute and comes from the
     * provider's clock: a wider margin.
     */
    const val LATE_PRINTED_MS = 10 * 60_000L

    /** Whether [candidate]'s text arrived too long after its payment for the phone's place to be the payment's. */
    fun late(candidate: PlaceCandidate): Boolean {
        val sent = candidate.sentAtMs
        if (sent != null && candidate.receivedAtMs - sent > LATE_SENT_MS) return true
        val printed = candidate.printedAtMs
        return printed != null && abs(candidate.receivedAtMs - printed) > LATE_PRINTED_MS
    }

    /** Whether a pair with [candidate] becomes a place: a payment's text, not yet located, that arrived promptly. */
    fun keeps(candidate: PlaceCandidate): Boolean = candidate.out && !candidate.located && !late(candidate)

    /** The place of [entry]: the most accurate of its messages' places, or null. Money in never has one. */
    fun of(entry: LedgerEntry, places: Map<MessageKey, PaymentPlace>): PaymentPlace? {
        if (entry.kind !in OUT_KINDS) return null
        return entry.messageKeys.mapNotNull { places[it] }
            .minWithOrNull(compareBy<PaymentPlace>({ it.accuracyM ?: Float.MAX_VALUE }, { it.fixAtMs }))
    }

    /** Every entry of [ledger] that has a place. */
    fun byEntry(ledger: Ledger, places: Map<MessageKey, PaymentPlace>): Map<TransactionKey, PaymentPlace> {
        if (places.isEmpty()) return emptyMap()
        return ledger.entries.mapNotNull { e -> of(e, places)?.let { e.key to it } }.toMap()
    }
}

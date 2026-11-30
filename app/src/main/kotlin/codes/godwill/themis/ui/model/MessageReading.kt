package codes.godwill.themis.ui.model

import androidx.compose.runtime.Immutable
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.data.db.MessageStamp
import codes.godwill.themis.data.db.OutcomeKind
import codes.godwill.themis.ui.format.TimeFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Where one sender's reading stands, in form as well as words on the screen. */
enum class ReadingStatus {
    /** Nothing has come from this sender yet: neither good nor bad. */
    NO_MESSAGES,

    /** Messages are coming and being understood. */
    OK,

    /** Something needs a look: see [SenderReadingUi.warning]. */
    WARNING,
}

/**
 * How one allowed sender's messages were read: counts and the newest dates, never text.
 * [read] is every stored message; it equals [transactions] + [evidence] + [ignored] +
 * [sensitive] + [unknown].
 */
@Immutable
data class SenderReadingUi(
    /** The sender as the phone shows it, such as "AirtelMoney". */
    val name: String,
    val read: Int,
    /** Became a transaction: a payment, transfer, deposit or withdrawal of its own. */
    val transactions: Int,
    /** Confirmed a transaction another message announces: a PesaLink or bank confirmation, a token. */
    val evidence: Int,
    /** Recognised and set aside: promotions, failed attempts, notices that move no money. */
    val ignored: Int,
    /** One-time PINs and codes: counted, never kept or shown. */
    val sensitive: Int,
    /** Not understood: a new or changed wording. */
    val unknown: Int,
    /** Of [unknown], how many arrived in the last [MessageReading.RECENT_DAYS] days. */
    val unknownRecent: Int,
    /** Of [unknown], how many still wait in Review (not set aside there). */
    val unknownWaiting: Int,
    /** The newest message's date, Nairobi time; null when none has come yet. */
    val newest: LocalDate?,
    /** The newest message that became a transaction or confirmed one, Nairobi time; null when none has. */
    val newestTransaction: LocalDate?,
    /** Calendar days (Nairobi) since the newest message, when the sender has gone quiet for unusually long; otherwise null. */
    val quietDays: Int?,
    /** Calendar days (Nairobi) since the newest transaction, when transactions have stopped for unusually long; otherwise null. */
    val transactionQuietDays: Int?,
    /** The share set aside in the last [MessageReading.RECENT_DAYS] days is well above this sender's own history. */
    val ignoredRising: Boolean,
) {
    val warning: Boolean get() = unknownRecent > 0 || unknownWaiting > 0 || quietDays != null || transactionQuietDays != null || ignoredRising

    val status: ReadingStatus get() = when {
        warning -> ReadingStatus.WARNING
        read == 0 -> ReadingStatus.NO_MESSAGES
        else -> ReadingStatus.OK
    }

    override fun toString(): String = "SenderReadingUi(hidden)"
}

/** The message-reading health screen: one row per allowed sender. */
@Immutable
data class MessageReadingUi(val senders: List<SenderReadingUi>) {
    /** How many senders need a look. */
    val warnings: Int get() = senders.count { it.warning }
    val unknown: Int get() = senders.sumOf { it.unknown }

    /** How many senders have sent nothing yet (and so cannot be said to be read normally). */
    val withoutMessages: Int get() = senders.count { it.status == ReadingStatus.NO_MESSAGES }

    override fun toString(): String = "MessageReadingUi(hidden)"
}

/**
 * Builds [MessageReadingUi] from the messages table's sender, outcome and time, and the kind of
 * event each one became. Pure, so the thresholds are tested.
 *
 * A sender needs a look when:
 *  - a message it sent in the last [RECENT_DAYS] days was not understood, or one that was not
 *    understood still waits in Review, however old (a changed wording shows here as unknown,
 *    never as missing money);
 *  - it has gone quiet for unusually long against its own history: the time since its newest
 *    message is more than [QUIET_FACTOR] times its median gap between messages and more than
 *    [QUIET_FLOOR_DAYS] days. A sender needs at least [MIN_GAPS] gaps of history first; before
 *    that a silence says nothing;
 *  - the same rule, run on its transactions alone (the messages that became an event), says its
 *    transactions have stopped, though other messages (promotions, notices) still come: a changed
 *    wording that the parsers now set aside instead of reading;
 *  - the share of its messages set aside in the last [RECENT_DAYS] days is more than
 *    [IGNORED_RISE_FACTOR] times the share set aside before then, with at least
 *    [IGNORED_RISE_MIN] set aside in the window and at least [IGNORED_MIN_HISTORY] messages
 *    before it: the same failure, caught sooner.
 *
 * Days are Nairobi calendar days: a message at 23:59 is a day old at 00:01.
 */
object MessageReading {
    const val RECENT_DAYS = 30
    const val QUIET_FACTOR = 3
    const val QUIET_FLOOR_DAYS = 14
    const val MIN_GAPS = 3
    const val IGNORED_RISE_FACTOR = 2
    const val IGNORED_RISE_MIN = 5
    const val IGNORED_MIN_HISTORY = 10

    /** The event kinds that confirm a transaction another message announces, rather than being one. */
    val EVIDENCE_KINDS: Set<String> = setOf(EventKind.EVIDENCE_SENT, EventKind.EVIDENCE_RECEIVED, EventKind.ELECTRICITY_TOKEN).map { it.name }.toSet()

    private const val DAY_MS = 86_400_000L

    /**
     * [unknownWaiting] is, by sender, how many not-understood messages still wait in Review; null
     * counts every one of them as waiting (nothing has been set aside).
     */
    fun map(
        stamps: List<MessageStamp>,
        allowedSenders: Set<String>,
        nowMs: Long,
        nameOf: (String) -> String,
        unknownWaiting: Map<String, Int>? = null,
    ): MessageReadingUi {
        val bySender = stamps.groupBy { it.sender }
        val rows = allowedSenders.map { sender ->
            val own = bySender[sender].orEmpty()
            val waiting = unknownWaiting?.get(sender) ?: if (unknownWaiting == null) own.count { it.outcome == OutcomeKind.UNKNOWN.name } else 0
            sender(nameOf(sender), own, nowMs, waiting)
        }
        return MessageReadingUi(rows.sortedBy { it.name.lowercase() })
    }

    private fun sender(name: String, stamps: List<MessageStamp>, nowMs: Long, waiting: Int): SenderReadingUi {
        fun count(kind: OutcomeKind) = stamps.count { it.outcome == kind.name }
        val recentFrom = nowMs - RECENT_DAYS * DAY_MS
        val times = stamps.map { it.receivedAtMs }.sorted()
        val events = stamps.filter { it.outcome == OutcomeKind.EVENT.name }
        val eventTimes = events.map { it.receivedAtMs }.sorted()
        val evidence = events.count { it.eventKind in EVIDENCE_KINDS }
        val newest = times.lastOrNull()
        val newestEvent = eventTimes.lastOrNull()
        return SenderReadingUi(
            name = name,
            read = stamps.size,
            transactions = events.size - evidence,
            evidence = evidence,
            ignored = count(OutcomeKind.IGNORED),
            sensitive = count(OutcomeKind.SENSITIVE),
            unknown = count(OutcomeKind.UNKNOWN),
            unknownRecent = stamps.count { it.outcome == OutcomeKind.UNKNOWN.name && it.receivedAtMs >= recentFrom },
            unknownWaiting = waiting.coerceAtMost(count(OutcomeKind.UNKNOWN)),
            newest = newest?.let(TimeFormat::date),
            newestTransaction = newestEvent?.let(TimeFormat::date),
            quietDays = if (newest != null && isQuiet(times, nowMs)) calendarDays(newest, nowMs) else null,
            transactionQuietDays = if (newestEvent != null && isQuiet(eventTimes, nowMs)) calendarDays(newestEvent, nowMs) else null,
            ignoredRising = ignoredRising(stamps, recentFrom),
        )
    }

    /** [times] sorted, oldest first. */
    fun isQuiet(times: List<Long>, nowMs: Long): Boolean {
        if (times.size < MIN_GAPS + 1) return false
        val gaps = times.zipWithNext { a, b -> b - a }
        val silence = nowMs - times.last()
        return silence > QUIET_FACTOR * median(gaps) && silence > QUIET_FLOOR_DAYS * DAY_MS
    }

    /** Nairobi calendar days from [fromMs] to [nowMs]: 23:59 to 00:01 the next day is one. */
    fun calendarDays(fromMs: Long, nowMs: Long): Int = ChronoUnit.DAYS.between(TimeFormat.date(fromMs), TimeFormat.date(nowMs)).toInt()

    /**
     * The share set aside since [recentFrom] is more than [IGNORED_RISE_FACTOR] times the share
     * before it, with at least [IGNORED_RISE_MIN] set aside since and [IGNORED_MIN_HISTORY]
     * messages before. Compared in whole numbers, so no rounding decides it.
     */
    fun ignoredRising(stamps: List<MessageStamp>, recentFrom: Long): Boolean {
        val (recent, before) = stamps.partition { it.receivedAtMs >= recentFrom }
        if (before.size < IGNORED_MIN_HISTORY || recent.isEmpty()) return false
        val recentIgnored = recent.count { it.outcome == OutcomeKind.IGNORED.name }.toLong()
        if (recentIgnored < IGNORED_RISE_MIN) return false
        val beforeIgnored = before.count { it.outcome == OutcomeKind.IGNORED.name }.toLong()
        // recentIgnored / recent > factor * beforeIgnored / before
        return recentIgnored * before.size > IGNORED_RISE_FACTOR * beforeIgnored * recent.size
    }

    /** The middle value; for an even count, the mean of the two middle values, rounded down to the millisecond. */
    fun median(values: List<Long>): Long {
        require(values.isNotEmpty())
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }
}

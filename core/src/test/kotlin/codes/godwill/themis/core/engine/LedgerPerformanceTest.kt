package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import org.junit.jupiter.api.Tag
import java.time.LocalDateTime
import codes.godwill.themis.core.testing.CpuTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * How long the engine takes on large synthetic inboxes. Tagged "performance" so it is easy to
 * find or run alone (gradle :core:test --tests '*LedgerPerformanceTest*'). Prints timings only.
 */
@Tag("performance")
class LedgerPerformanceTest {
    private val engine = LedgerEngine()
    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000", names = listOf("JANE EXAMPLE"))
    private val base = LocalDateTime.of(2026, 3, 10, 10, 0)
    private fun ms(m: Long) = base.plusMinutes(m).atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(w: Long) = Money(w * 100)

    private fun absa(k: String, template: String, kind: EventKind, a: Long, t: Long, name: String? = null) = ParsedEvent(
        MessageKey(k), Provider.ABSA, TemplateId(template), 1, kind, EventStatus.COMPLETED, kes(a), counterpartyName = name,
        accountReference = "XX0000", sentAtMs = t, receivedAtMs = t + 2000,
    )

    private fun airtel(k: String, template: String, kind: EventKind, a: Long, id: String, minute: Long, bal: Long, name: String) = ParsedEvent(
        MessageKey(k), Provider.AIRTEL_MONEY, TemplateId(template), 1, kind, EventStatus.COMPLETED, kes(a), kes(0), kes(bal),
        name, "0700000050", primaryId = id, printedTime = base.plusMinutes(minute), sentAtMs = ms(minute), receivedAtMs = ms(minute) + 1000,
    )

    private fun pesalink(k: String, a: Long, t: Long) = ParsedEvent(
        MessageKey(k), Provider.PESALINK, TemplateId("pesalink.sent"), 1, EventKind.EVIDENCE_SENT, amount = kes(a),
        counterpartyName = "JOHN EXAMPLE", accountReference = "****9999", counterpartyInstitution = "EXAMPLE BANK",
        sentAtMs = t, receivedAtMs = t + 500,
    )

    /** A mixed inbox: one event every three minutes across every kind the engine joins or pairs. */
    private fun inbox(n: Int): List<ParsedEvent> {
        val rnd = Random(7)
        val evs = ArrayList<ParsedEvent>(n)
        var bal = 1_000_000_000L
        for (i in 0 until n) {
            val minute = i.toLong() * 3
            val a = 100L + rnd.nextLong(0, 50) * 10
            val id = "TEST%07d".format(i)
            when (i % 10) {
                0 -> { bal += a; evs += airtel("r$i", "airtel.received", EventKind.RECEIPT, a, id, minute, bal, "JOHN EXAMPLE") }
                1, 2, 3 -> { bal -= a; evs += airtel("s$i", "airtel.send_to_person", EventKind.SEND_TO_PERSON, a, id, minute, bal, "JOHN EXAMPLE") }
                4, 5 -> evs += absa("d$i", "absa.account_debit", EventKind.ACCOUNT_DEBIT, a, ms(minute))
                6 -> evs += absa("k$i", "absa.card_debit", EventKind.CARD_DEBIT, a, ms(minute), name = "EXAMPLE SHOP")
                7 -> evs += pesalink("pl$i", a, ms(minute))
                8 -> evs += absa("c$i", "absa.account_credit", EventKind.ACCOUNT_CREDIT, a, ms(minute))
                else -> evs += absa("v$i", "absa.reversal", EventKind.REVERSAL, a, ms(minute))
            }
        }
        return evs
    }

    /**
     * The fastest of five runs, in milliseconds of this thread's CPU time ([CpuTime]): a busy
     * machine (the full suite runs its test classes in parallel) slows the wall clock, not this.
     */
    private fun timeMs(events: List<ParsedEvent>): Long = CpuTime.bestMs { engine.build(events, own) }

    @Test
    fun `performance - 50,000 events build within two seconds and four times as many events take well under sixteen times as long`() {
        engine.build(inbox(5_000), own) // warm the JIT
        val timings = listOf(5_000, 10_000, 25_000, 50_000, 100_000).associateWith { timeMs(inbox(it)) }
        timings.forEach { (n, t) -> println("performance events=$n cpuMs=$t") }
        val t25 = maxOf(timings.getValue(25_000), 1)
        val t50 = timings.getValue(50_000)
        val t100 = timings.getValue(100_000)
        assertTrue(t50 <= 2_000, "50,000 events took $t50 ms of CPU time")
        // Growth, not a stopwatch: four times the events at roughly linear cost is about four
        // times the time; a pairwise (quadratic) step would be sixteen. Eight leaves room for
        // noise in a small measurement and still catches quadratic growth.
        assertTrue(t100 < 8 * t25, "100,000 events took $t100 ms against $t25 ms for 25,000")
    }

    @Test
    fun `performance - a dense day of same-amount debits and receipts stays fast`() {
        // One event every 20 seconds, all of one amount: every receipt is a probable partner of many debits.
        val evs = ArrayList<ParsedEvent>()
        var bal = 1_000_000_000L
        for (i in 0 until 4_000) {
            val t = ms(0) + i * 20_000L
            if (i % 2 == 0) {
                evs += absa("d$i", "absa.account_debit", EventKind.ACCOUNT_DEBIT, 1000, t)
            } else {
                bal += 1000
                evs += ParsedEvent(
                    MessageKey("r$i"), Provider.AIRTEL_MONEY, TemplateId("airtel.received"), 1, EventKind.RECEIPT, EventStatus.COMPLETED,
                    kes(1000), null, kes(bal), "JOHN EXAMPLE", primaryId = "TEST%07d".format(i), sentAtMs = t, receivedAtMs = t + 1000,
                )
            }
        }
        engine.build(evs.take(500), own)
        val t = timeMs(evs)
        println("performance dense events=${evs.size} cpuMs=$t")
        assertTrue(t <= 2_000, "a dense day took $t ms of CPU time")
    }
}

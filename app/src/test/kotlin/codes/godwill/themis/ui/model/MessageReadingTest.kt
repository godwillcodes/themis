package codes.godwill.themis.ui.model

import codes.godwill.themis.data.db.MessageStamp
import codes.godwill.themis.data.db.OutcomeKind
import codes.godwill.themis.ui.state.AppStateBuilder
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The message-reading health counts and warning thresholds. Counts and times only, never text. */
class MessageReadingTest {

    private val day = 86_400_000L
    private val now = Instant.parse("2026-11-30T09:00:00Z").toEpochMilli()
    private val senders = setOf("airtelmoney", "absabank", "pesalink", "kenya power")

    private fun stamp(sender: String, outcome: OutcomeKind, at: Long, kind: String? = if (outcome == OutcomeKind.EVENT) "PAYMENT" else null) =
        MessageStamp(sender, outcome.name, at, kind)

    private fun map(stamps: List<MessageStamp>, at: Long = now, waiting: Map<String, Int>? = null) =
        MessageReading.map(stamps, senders, at, AppStateBuilder::senderName, waiting)

    private fun MessageReadingUi.of(name: String) = senders.single { it.name == name }

    @Test fun `counts each outcome per sender and lists every allowed sender, by name`() {
        val stamps = listOf(
            stamp("airtelmoney", OutcomeKind.EVENT, now - 5 * day),
            stamp("airtelmoney", OutcomeKind.EVENT, now - 4 * day),
            stamp("airtelmoney", OutcomeKind.IGNORED, now - 3 * day),
            stamp("airtelmoney", OutcomeKind.UNKNOWN, now - 2 * day),
            stamp("absabank", OutcomeKind.SENSITIVE, now - day),
            stamp("absabank", OutcomeKind.EVENT, now - day),
            // Not an allowed sender: never shown.
            stamp("someone else", OutcomeKind.EVENT, now),
        )
        val ui = map(stamps)
        assertEquals(listOf("AbsaBank", "AirtelMoney", "Kenya Power", "PesaLink"), ui.senders.map { it.name })
        val airtel = ui.of("AirtelMoney")
        assertEquals(listOf(4, 2, 0, 1, 0, 1), listOf(airtel.read, airtel.transactions, airtel.evidence, airtel.ignored, airtel.sensitive, airtel.unknown))
        val absa = ui.of("AbsaBank")
        assertEquals(listOf(2, 1, 0, 0, 1, 0), listOf(absa.read, absa.transactions, absa.evidence, absa.ignored, absa.sensitive, absa.unknown))
        val none = ui.of("PesaLink")
        assertEquals(0, none.read)
        assertNull(none.newest)
        assertFalse(none.warning, "a sender that has never written is not a warning")
        assertEquals(ReadingStatus.NO_MESSAGES, none.status, "nor is it reading normally")
        assertEquals(ReadingStatus.OK, absa.status)
        assertEquals(ReadingStatus.WARNING, airtel.status)
        assertEquals(1, ui.unknown)
        assertEquals(1, ui.warnings)
    }

    @Test fun `the newest date is Nairobi's`() {
        // 22:30 UTC on 31 January is 01:30 on 1 February in Nairobi.
        val late = Instant.parse("2026-01-31T22:30:00Z").toEpochMilli()
        val early = Instant.parse("2026-01-31T20:59:00Z").toEpochMilli()
        val ui = map(listOf(stamp("absabank", OutcomeKind.EVENT, early), stamp("absabank", OutcomeKind.EVENT, late)), at = late + day)
        assertEquals(LocalDate.of(2026, 2, 1), ui.of("AbsaBank").newest)
        assertEquals(LocalDate.of(2026, 1, 31), map(listOf(stamp("absabank", OutcomeKind.EVENT, early)), at = late).of("AbsaBank").newest)
    }

    // ---- Unknown in the last 30 days ----------------------------------------------------------------

    @Test fun `an unknown message warns for 30 days, to the millisecond, once set aside in Review`() {
        val edge = now - 30 * day
        val setAside = mapOf("absabank" to 0)
        val inWindow = map(listOf(stamp("absabank", OutcomeKind.UNKNOWN, edge)), waiting = setAside).of("AbsaBank")
        assertEquals(1, inWindow.unknownRecent)
        assertTrue(inWindow.warning)
        val outside = map(listOf(stamp("absabank", OutcomeKind.UNKNOWN, edge - 1)), waiting = setAside).of("AbsaBank")
        assertEquals(0, outside.unknownRecent)
        assertEquals(1, outside.unknown, "still counted")
        assertFalse(outside.warning)
    }

    @Test fun `an unknown message still waiting in Review warns however old it is`() {
        val old = listOf(stamp("absabank", OutcomeKind.UNKNOWN, now - 31 * day))
        val waiting = map(old, waiting = mapOf("absabank" to 1)).of("AbsaBank")
        assertEquals(0, waiting.unknownRecent)
        assertEquals(1, waiting.unknownWaiting)
        assertTrue(waiting.warning)
        assertEquals(ReadingStatus.WARNING, waiting.status, "the pill agrees with the count")
        // With nothing said about Review, every unknown message counts as waiting (fail closed).
        assertTrue(map(old).of("AbsaBank").warning)
        // A sender missing from the map has none waiting.
        assertFalse(map(old, waiting = emptyMap()).of("AbsaBank").warning)
    }

    @Test fun `only unknown messages count towards the unknown warning`() {
        val recent = OutcomeKind.entries.filter { it != OutcomeKind.UNKNOWN }.map { stamp("absabank", it, now - day) }
        val absa = map(recent).of("AbsaBank")
        assertEquals(0, absa.unknownRecent)
        assertFalse(absa.warning)
    }

    // ---- Quiet for unusually long ---------------------------------------------------------------------

    /** [count] messages [gap] apart, the newest [silence] before now. */
    private fun regular(count: Int, gap: Long, silence: Long) =
        (0 until count).map { i -> stamp("airtelmoney", OutcomeKind.EVENT, now - silence - (count - 1 - i) * gap) }

    @Test fun `with frequent messages the 14-day floor decides`() {
        // Median gap one day: three times that is three days, so the floor of 14 days applies.
        assertNull(map(regular(10, day, 14 * day)).of("AirtelMoney").quietDays)
        assertEquals(14, map(regular(10, day, 14 * day + 1)).of("AirtelMoney").quietDays)
        assertTrue(map(regular(10, day, 14 * day + 1)).of("AirtelMoney").warning)
    }

    @Test fun `with sparse messages three times the median gap decides`() {
        // Median gap ten days: quiet only after more than 30 days, though 14 have passed.
        assertNull(map(regular(6, 10 * day, 20 * day)).of("AirtelMoney").quietDays)
        assertNull(map(regular(6, 10 * day, 30 * day)).of("AirtelMoney").quietDays)
        assertEquals(30, map(regular(6, 10 * day, 30 * day + 1)).of("AirtelMoney").quietDays)
    }

    @Test fun `a sender needs three gaps of history before a silence means anything`() {
        assertNull(map(regular(3, day, 100 * day)).of("AirtelMoney").quietDays)
        assertEquals(100, map(regular(4, day, 100 * day)).of("AirtelMoney").quietDays)
    }

    @Test fun `quiet counts Nairobi calendar days`() {
        // Now is 12:00 in Nairobi; 20 days and 23:59:59.999 before that is 12:00:00.001, 21 days back.
        assertEquals(21, map(regular(5, day, 20 * day + day - 1)).of("AirtelMoney").quietDays)
        assertEquals(20, map(regular(5, day, 20 * day)).of("AirtelMoney").quietDays)
    }

    @Test fun `a message at 23-59 is a day older at 00-01`() {
        // The newest at 23:59 Nairobi, now 00:01 fourteen days (and two minutes) later: 15 calendar days.
        val newest = java.time.LocalDateTime.of(2026, 11, 1, 23, 59).atZone(codes.godwill.themis.core.NAIROBI).toInstant().toEpochMilli()
        val at = java.time.LocalDateTime.of(2026, 11, 16, 0, 1).atZone(codes.godwill.themis.core.NAIROBI).toInstant().toEpochMilli()
        val stamps = (0 until 10).map { i -> stamp("airtelmoney", OutcomeKind.EVENT, newest - i * day) }
        assertEquals(15, map(stamps, at = at).of("AirtelMoney").quietDays)
        assertEquals(15, MessageReading.calendarDays(newest, at))
        assertEquals(14, ((at - newest) / day).toInt(), "elapsed time alone would say 14")
    }

    @Test fun `the median is of the gaps between messages, in time order`() {
        // Gaps 1, 1, 1 and 40 days: the median is one day, so 15 days of silence is quiet.
        val times = listOf(0L, day, 2 * day, 3 * day, 43 * day)
        assertTrue(MessageReading.isQuiet(times, 43 * day + 15 * day))
        // Out of order in the table, the same once sorted.
        val stamps = times.reversed().map { stamp("airtelmoney", OutcomeKind.EVENT, now - 58 * day + it) }
        assertEquals(15, map(stamps).of("AirtelMoney").quietDays)
    }

    @Test fun `median of odd and even counts`() {
        assertEquals(2L, MessageReading.median(listOf(3L, 1L, 2L)))
        assertEquals(3L, MessageReading.median(listOf(10L, 1L, 4L, 2L)))
        assertEquals(2L, MessageReading.median(listOf(1L, 4L)))
        assertEquals(7L, MessageReading.median(listOf(7L)))
    }

    @Test fun `both warnings at once count the sender once`() {
        val stamps = regular(10, day, 20 * day) + stamp("absabank", OutcomeKind.UNKNOWN, now - day) +
            stamp("airtelmoney", OutcomeKind.UNKNOWN, now - 25 * day)
        val ui = map(stamps)
        assertEquals(2, ui.warnings)
        assertTrue(ui.of("AirtelMoney").unknownRecent == 1 && ui.of("AirtelMoney").quietDays != null)
    }

    @Test fun `the thresholds are the ones the screen states`() {
        assertEquals(30, MessageReading.RECENT_DAYS)
        assertEquals(3, MessageReading.QUIET_FACTOR)
        assertEquals(14, MessageReading.QUIET_FLOOR_DAYS)
        assertEquals(3, MessageReading.MIN_GAPS)
        assertEquals(2, MessageReading.IGNORED_RISE_FACTOR)
        assertEquals(5, MessageReading.IGNORED_RISE_MIN)
        assertEquals(10, MessageReading.IGNORED_MIN_HISTORY)
    }

    // ---- Transactions, and evidence of them ------------------------------------------------------------

    @Test fun `evidence is counted apart from transactions`() {
        val stamps = listOf(
            stamp("pesalink", OutcomeKind.EVENT, now - day, kind = "EVIDENCE_SENT"),
            stamp("pesalink", OutcomeKind.EVENT, now - day, kind = "EVIDENCE_RECEIVED"),
            stamp("kenya power", OutcomeKind.EVENT, now - day, kind = "ELECTRICITY_TOKEN"),
            stamp("absabank", OutcomeKind.EVENT, now - day, kind = "EVIDENCE_SENT"),
            stamp("absabank", OutcomeKind.EVENT, now - day, kind = "CARD_DEBIT"),
        )
        val ui = map(stamps)
        assertEquals(0 to 2, ui.of("PesaLink").let { it.transactions to it.evidence })
        assertEquals(0 to 1, ui.of("Kenya Power").let { it.transactions to it.evidence })
        assertEquals(1 to 1, ui.of("AbsaBank").let { it.transactions to it.evidence })
        assertEquals(setOf("EVIDENCE_SENT", "EVIDENCE_RECEIVED", "ELECTRICITY_TOKEN"), MessageReading.EVIDENCE_KINDS)
    }

    // ---- Transactions stop, or are set aside, while messages still come ------------------------------

    @Test fun `transactions that stop while set-aside messages still come warn`() {
        // A daily transaction from 200 to 60 days ago, then only messages set aside, every two days, to today.
        val events = (60..200).map { d -> stamp("airtelmoney", OutcomeKind.EVENT, now - d * day) }
        val ignored = (0..58 step 2).map { d -> stamp("airtelmoney", OutcomeKind.IGNORED, now - d * day) }
        val airtel = map(events + ignored).of("AirtelMoney")
        assertNull(airtel.quietDays, "messages still come")
        assertEquals(60, airtel.transactionQuietDays)
        assertTrue(airtel.ignoredRising)
        assertTrue(airtel.warning)
        assertEquals(TimeFormatDate(now - 60 * day), airtel.newestTransaction)
        assertEquals(TimeFormatDate(now), airtel.newest)
    }

    private fun TimeFormatDate(ms: Long) = codes.godwill.themis.ui.format.TimeFormat.date(ms)

    @Test fun `a rise in the share set aside warns on its own`() {
        // Daily transactions throughout, with one message set aside a week before; then one set aside every day for the last 30.
        val events = (0..200).map { d -> stamp("airtelmoney", OutcomeKind.EVENT, now - d * day - 1_000) }
        val before = (31..200 step 7).map { d -> stamp("airtelmoney", OutcomeKind.IGNORED, now - d * day) }
        val recent = (0..29).map { d -> stamp("airtelmoney", OutcomeKind.IGNORED, now - d * day) }
        val airtel = map(events + before + recent).of("AirtelMoney")
        assertNull(airtel.transactionQuietDays)
        assertTrue(airtel.ignoredRising)
        // The same share as before (one a week) is no rise.
        val steady = (0..30 step 7).map { d -> stamp("airtelmoney", OutcomeKind.IGNORED, now - d * day) }
        assertFalse(map(events + before + steady).of("AirtelMoney").ignoredRising)
    }

    @Test fun `the set-aside rise needs five set aside, double the share, and history before`() {
        val history = (31..60).map { d -> stamp("airtelmoney", OutcomeKind.EVENT, now - d * day) }
        val four = (0..3).map { d -> stamp("airtelmoney", OutcomeKind.IGNORED, now - d * day) }
        assertFalse(map(history + four).of("AirtelMoney").ignoredRising, "four is not enough")
        val five = (0..4).map { d -> stamp("airtelmoney", OutcomeKind.IGNORED, now - d * day) }
        assertTrue(map(history + five).of("AirtelMoney").ignoredRising)
        // Nine messages before the window: too little history to compare with.
        assertFalse(map(history.take(9) + five).of("AirtelMoney").ignoredRising)
        // Exactly double the share is not more than double: 10 of 20 before (50%), 5 of 5 now (100%).
        val half = (31..50).map { d -> stamp("airtelmoney", if (d % 2 == 0) OutcomeKind.IGNORED else OutcomeKind.EVENT, now - d * day) }
        assertFalse(MessageReading.ignoredRising(half + five, now - 30 * day))
    }

    @Test fun `with transactions still coming, the transaction rule stays quiet`() {
        val airtel = map(regular(30, day, day)).of("AirtelMoney")
        assertNull(airtel.transactionQuietDays)
        assertFalse(airtel.ignoredRising)
        assertFalse(airtel.warning)
    }

    @Test fun `models print nothing they hold`() {
        val ui = map(listOf(stamp("airtelmoney", OutcomeKind.EVENT, now)))
        assertEquals("MessageReadingUi(hidden)", ui.toString())
        assertEquals("SenderReadingUi(hidden)", ui.senders.first().toString())
        assertEquals("MessageStamp(hidden)", stamp("airtelmoney", OutcomeKind.EVENT, now).toString())
    }
}

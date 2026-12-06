package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.testing.CpuTime
import codes.godwill.themis.core.Classifier
import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every fixture is synthetic: made-up IDs, names, numbers and amounts. */
class AirtelMoneyParserTest {

    private val parser = AirtelMoneyParser()
    private val key = MessageKey("abcdefabcdefabcdefabcdefabcdefab")
    private val receivedAt = 1_800_000_000_000L
    private val sentAt = 1_799_999_990_000L

    private fun raw(body: String) = RawMessage("AirtelMoney", receivedAt, sentAt, Direction.INBOUND, body)

    private fun parse(body: String): Outcome = parser.parse(raw(body), key)

    private fun event(body: String): ParsedEvent {
        val outcome = parse(body)
        assertIs<Outcome.Event>(outcome)
        return outcome.event
    }

    private fun ksh(whole: Long, cents: Long = 0) = Money(whole * 100 + cents)

    private fun assertIgnored(name: String, body: String) {
        val outcome = parse(body)
        assertIs<Outcome.Ignored>(outcome)
        assertEquals(name, outcome.template.value)
    }

    private fun assertUnknown(body: String) {
        assertIs<Outcome.Unknown>(parse(body))
    }

    private fun assertCommon(e: ParsedEvent, template: String, kind: EventKind) {
        assertEquals(key, e.messageKey)
        assertEquals(Provider.AIRTEL_MONEY, e.provider)
        assertEquals(template, e.template.value)
        assertEquals(1, e.parserVersion)
        assertEquals(kind, e.kind)
        assertEquals(EventStatus.COMPLETED, e.status)
        assertEquals(sentAt, e.sentAtMs)
        assertEquals(receivedAt, e.receivedAtMs)
        assertNull(e.location)
        assertNull(e.countryCode)
    }

    @Test
    fun `the parser claims the Airtel Money sender in every capitalisation`() {
        assertEquals(setOf("airtelmoney"), parser.senders)
        assertEquals(1, parser.version)
        val classifier = Classifier(listOf(parser), KeyMaker("an-example-secret-of-enough-length".toByteArray()))
        val body = "TEST0000001. Ksh 100 sent to JANE EXAMPLE 0700000001 on 01/02/26 at 1:00 PM. Fee: Ksh 0 Bal: Ksh 100."
        for (sender in listOf("airtelmoney", "AirtelMoney", "AIRTELMONEY")) {
            val classified = classifier.classify(RawMessage(sender, receivedAt, null, Direction.INBOUND, body))
            assertIs<Outcome.Event>(classified?.outcome)
        }
    }

    // ---- 1. Send to a person ----

    @Test
    fun `send to a person with an MPESA ID`() {
        val e = event(
            "TEST0000001. Ksh 1,250 sent to JANE EXAMPLE 0700000012 on 28/11/26 at 1:14 PM. " +
                "Fee: Ksh 13 Bal: Ksh 8,410.55. MPESA ID: TEST0000002"
        )
        assertCommon(e, "airtel.send_to_person", EventKind.SEND_TO_PERSON)
        assertEquals(ksh(1250), e.amount)
        assertEquals(ksh(13), e.fee)
        assertEquals(ksh(8410, 55), e.balanceAfter)
        assertEquals("JANE EXAMPLE", e.counterpartyName)
        assertEquals("0700000012", e.counterpartyNumber)
        assertNull(e.accountReference)
        assertEquals("TEST0000001", e.primaryId)
        assertEquals("TEST0000002", e.secondaryId)
        assertEquals(LocalDateTime.of(2026, 11, 28, 13, 14), e.printedTime)
    }

    @Test
    fun `send to a person in mixed case, in the morning, with no MPESA ID`() {
        val e = event("test0000003. Ksh 500 sent to Jane Example 0700000013 on 03/04/26 at 9:05 AM. Fee: Ksh 7 Bal: Ksh 1,000.")
        assertCommon(e, "airtel.send_to_person", EventKind.SEND_TO_PERSON)
        assertEquals(ksh(500), e.amount)
        assertEquals(ksh(7), e.fee)
        assertEquals(ksh(1000), e.balanceAfter)
        assertEquals("Jane Example", e.counterpartyName)
        assertEquals("0700000013", e.counterpartyNumber)
        assertEquals("TEST0000003", e.primaryId, "IDs are upper-cased")
        assertNull(e.secondaryId)
        assertEquals(LocalDateTime.of(2026, 4, 3, 9, 5), e.printedTime)
    }

    @Test
    fun `twelve o'clock is read correctly on both sides of noon`() {
        val midnight = event("TEST0000004. Ksh 10 sent to JANE EXAMPLE 0700000014 on 15/06/26 at 12:30 AM. Fee: Ksh 0 Bal: Ksh 90.")
        assertEquals(LocalDateTime.of(2026, 6, 15, 0, 30), midnight.printedTime)
        val noon = event("TEST0000005. Ksh 10 sent to JANE EXAMPLE 0700000014 on 15/06/26 at 12:30 PM. Fee: Ksh 0 Bal: Ksh 80.")
        assertEquals(LocalDateTime.of(2026, 6, 15, 12, 30), noon.printedTime)
    }

    @Test
    fun `extra spaces and line breaks are tolerated`() {
        val e = event("TEST0000006.  Ksh 200 sent to JANE  EXAMPLE 0700000015\non 01/01/26 at 8:00 PM.\nFee: Ksh 0 Bal: Ksh 300. ")
        assertEquals("JANE EXAMPLE", e.counterpartyName)
        assertEquals(LocalDateTime.of(2026, 1, 1, 20, 0), e.printedTime)
    }

    // ---- 2. Generic till payment ----

    @Test
    fun `generic till payment`() {
        val e = event(
            "TEST0000001. Ksh 450 paid to Lipa Na Mpesa via Airtel Money on 28/11/26 at 9:05 AM. " +
                "Fee: Ksh 0 Bal: Ksh 2,000. MPESA ID: TEST0000002"
        )
        assertCommon(e, "airtel.till_generic", EventKind.PAYMENT)
        assertEquals(ksh(450), e.amount)
        assertEquals(ksh(0), e.fee)
        assertEquals(ksh(2000), e.balanceAfter)
        assertNull(e.counterpartyName, "the generic message names no merchant; its paired message does")
        assertNull(e.counterpartyNumber)
        assertNull(e.accountReference)
        assertEquals("TEST0000001", e.primaryId)
        assertEquals("TEST0000002", e.secondaryId)
        assertEquals(LocalDateTime.of(2026, 11, 28, 9, 5), e.printedTime)
    }

    // ---- 3. Paybill or till with a named recipient ----

    @Test
    fun `named payment with an account, four-digit year and 24-hour clock`() {
        val e = event(
            "TEST0000001. Ksh 450 paid to EXAMPLE SHOP account 123456 on 28/11/2026 13:05 " +
                "Fee Ksh 0 Bal:Ksh 2,000. MPESA ID:TEST0000002"
        )
        assertCommon(e, "airtel.pay_account", EventKind.PAYMENT)
        assertEquals(ksh(450), e.amount)
        assertEquals(ksh(0), e.fee)
        assertEquals(ksh(2000), e.balanceAfter)
        assertEquals("EXAMPLE SHOP", e.counterpartyName)
        assertNull(e.counterpartyNumber)
        assertEquals("123456", e.accountReference)
        assertEquals("TEST0000001", e.primaryId)
        assertEquals("TEST0000002", e.secondaryId)
        assertEquals(LocalDateTime.of(2026, 11, 28, 13, 5), e.printedTime)
    }

    @Test
    fun `named payment with no space before Fee and a colon after it`() {
        val e = event(
            "TEST0000011. Ksh 1,000 paid to EXAMPLE SHOP account 123456 on 05/03/2026 07:45Fee: Ksh 10 " +
                "Bal:Ksh 500.50. MPESA ID:TEST0000012"
        )
        assertCommon(e, "airtel.pay_account", EventKind.PAYMENT)
        assertEquals(ksh(1000), e.amount)
        assertEquals(ksh(10), e.fee)
        assertEquals(ksh(500, 50), e.balanceAfter)
        assertEquals(LocalDateTime.of(2026, 3, 5, 7, 45), e.printedTime)
        assertEquals("TEST0000012", e.secondaryId)
    }

    @Test
    fun `named payment whose name holds a number and whose ID is followed by a space`() {
        val e = event(
            "TEST0000021 Ksh 300 paid to EXAMPLE SHOP 2 account 9876 on 20/10/2026 18:00 Fee Ksh 0 Bal:Ksh 700. " +
                "MPESA ID:TEST0000022"
        )
        assertCommon(e, "airtel.pay_account", EventKind.PAYMENT)
        assertEquals(ksh(300), e.amount)
        assertEquals(ksh(0), e.fee)
        assertEquals(ksh(700), e.balanceAfter)
        assertEquals("EXAMPLE SHOP 2", e.counterpartyName)
        assertEquals("9876", e.accountReference)
        assertEquals("TEST0000021", e.primaryId)
        assertEquals("TEST0000022", e.secondaryId)
        assertEquals(LocalDateTime.of(2026, 10, 20, 18, 0), e.printedTime)
    }

    @Test
    fun `the two messages of one till payment share their first ID`() {
        val generic = event(
            "TEST0000031. Ksh 450 paid to Lipa Na Mpesa via Airtel Money on 28/11/26 at 1:05 PM. " +
                "Fee: Ksh 0 Bal: Ksh 2,000. MPESA ID: TEST0000032"
        )
        val named = event(
            "TEST0000031. Ksh 450 paid to EXAMPLE SHOP account 123456 on 28/11/2026 13:05 Fee Ksh 0 Bal:Ksh 2,000. " +
                "MPESA ID:TEST0000032"
        )
        assertEquals(generic.primaryId, named.primaryId)
        assertEquals(generic.amount, named.amount)
        assertEquals(generic.printedTime, named.printedTime)
    }

    // ---- 4. Money received ----

    @Test
    fun `money received`() {
        val e = event("TEST0000001. You have received Ksh 2,000 from JANE EXAMPLE on 28/11/26 1:14 PM. Bal: Ksh 3,000.")
        assertCommon(e, "airtel.received", EventKind.RECEIPT)
        assertEquals(ksh(2000), e.amount)
        assertNull(e.fee)
        assertEquals(ksh(3000), e.balanceAfter)
        assertEquals("JANE EXAMPLE", e.counterpartyName)
        assertNull(e.counterpartyNumber)
        assertNull(e.accountReference)
        assertEquals("TEST0000001", e.primaryId)
        assertNull(e.secondaryId)
        assertEquals(LocalDateTime.of(2026, 11, 28, 13, 14), e.printedTime)
    }

    // ---- 5. Electricity and other confirmed payments ----

    @Test
    fun `electricity payment`() {
        val e = event(
            "TEST0000001 Confirmed. Ksh 500 successfully paid to Kenya Power and Lighting Co Ltd on 28/11/26 at 7:02 PM. " +
                "Fee: Ksh 0 Bal: Ksh 1,500."
        )
        assertCommon(e, "airtel.electricity", EventKind.PAYMENT)
        assertEquals(ksh(500), e.amount)
        assertEquals(ksh(0), e.fee)
        assertEquals(ksh(1500), e.balanceAfter)
        assertEquals("Kenya Power and Lighting Co Ltd", e.counterpartyName)
        assertNull(e.counterpartyNumber)
        assertNull(e.accountReference)
        assertEquals("TEST0000001", e.primaryId)
        assertNull(e.secondaryId)
        assertEquals(LocalDateTime.of(2026, 11, 28, 19, 2), e.printedTime)
    }

    // ---- 6. Data bundle ----

    @Test
    fun `data bundle`() {
        val e = event(
            "TEST0000001 Confirmed. Bundle purchase successful of Ksh 99 via Airtel Networks Kenya Ltd on 28/11/26 at 10:00 PM. " +
                "Bal: Ksh 401."
        )
        assertCommon(e, "airtel.bundle", EventKind.BUNDLE_PURCHASE)
        assertEquals(ksh(99), e.amount)
        assertNull(e.fee)
        assertEquals(ksh(401), e.balanceAfter)
        assertEquals("Airtel Networks Kenya Ltd", e.counterpartyName)
        assertNull(e.counterpartyNumber)
        assertNull(e.accountReference)
        assertEquals("TEST0000001", e.primaryId)
        assertNull(e.secondaryId)
        assertEquals(LocalDateTime.of(2026, 11, 28, 22, 0), e.printedTime)
    }

    // ---- 7. Airtime ----

    @Test
    fun `airtime top-up prints no date`() {
        val e = event(
            "TEST0000001 Successful. Airtime top up for line 0700000012 of Ksh 50 is successful. Bal: Ksh 351. " +
                "To check your airtime balance, dial *131#"
        )
        assertCommon(e, "airtel.airtime", EventKind.AIRTIME_TOP_UP)
        assertEquals(ksh(50), e.amount)
        assertNull(e.fee)
        assertEquals(ksh(351), e.balanceAfter)
        assertNull(e.counterpartyName)
        assertEquals("0700000012", e.counterpartyNumber)
        assertNull(e.accountReference)
        assertEquals("TEST0000001", e.primaryId)
        assertNull(e.secondaryId)
        assertNull(e.printedTime)
    }

    // ---- Ignored templates, each with a near miss ----

    @Test
    fun `a failed transaction is ignored`() {
        assertIgnored(
            "airtel.failed",
            "Your transaction has failed. Your Airtel Money balance is Ksh 1,000. Please try again later. TID: TEST0000001",
        )
    }

    @Test
    fun `a message that only resembles a failure is not ignored`() {
        assertUnknown("Your transaction has been completed. Your Airtel Money balance is Ksh 1,000. TID: TEST0000001")
    }

    @Test
    fun `a wrong PIN notice is ignored`() {
        assertIgnored(
            "airtel.wrong_pin",
            "Transaction Failed. Wrong PIN entered. Forgot your PIN? To RESET it, dial *100#, select My Account.",
        )
    }

    @Test
    fun `a message that only resembles a wrong PIN notice is not ignored`() {
        assertUnknown("Transaction Failed. Insufficient funds. Please top up and try again.")
    }

    @Test
    fun `a bonus promotion is ignored and never becomes money received`() {
        val outcome = parse(
            "Congratulations! You have received KES 20 in your BONUS wallet. To check balance/ claim your bonus, Dial*100#"
        )
        assertIs<Outcome.Ignored>(outcome)
        assertEquals("airtel.bonus_promo", outcome.template.value)
    }

    @Test
    fun `a bonus promotion with an ID in front still never becomes money received`() {
        val outcome = parse(
            "TEST0000001. You have received Ksh 20 in your BONUS wallet on 28/11/26 1:14 PM. Bal: Ksh 3,000."
        )
        assertTrue(outcome !is Outcome.Event, "a bonus credit must never be read as a receipt")
    }

    @Test
    fun `a congratulation that is not about the bonus wallet is not ignored`() {
        assertUnknown("Congratulations! You have received KES 20 from JANE EXAMPLE.")
        assertUnknown("Congratulations! You have won a prize. Dial *100# to claim.")
    }

    @Test
    fun `the tariff notice is ignored`() {
        assertIgnored(
            "airtel.notice",
            "As we enhance our services, charges for sending money to other networks will change from 01/01/27. Dial *100#.",
        )
    }

    @Test
    fun `a message that only resembles the tariff notice is not ignored`() {
        assertUnknown("As we enhance our services, the app will be unavailable tonight.")
    }

    // ---- Near misses on the money templates ----

    @Test
    fun `money templates with a missing or broken part are unknown`() {
        // No balance.
        assertUnknown("TEST0000001. Ksh 1,250 sent to JANE EXAMPLE 0700000012 on 28/11/26 at 1:14 PM. Fee: Ksh 13")
        // Amount with a malformed grouping.
        assertUnknown("TEST0000001. Ksh 1,25 sent to JANE EXAMPLE 0700000012 on 28/11/26 at 1:14 PM. Fee: Ksh 13 Bal: Ksh 10.")
        // Impossible date.
        assertUnknown("TEST0000001. Ksh 100 sent to JANE EXAMPLE 0700000012 on 31/02/26 at 1:14 PM. Fee: Ksh 0 Bal: Ksh 10.")
        // Impossible 12-hour clock.
        assertUnknown("TEST0000001. Ksh 100 sent to JANE EXAMPLE 0700000012 on 28/11/26 at 13:14 PM. Fee: Ksh 0 Bal: Ksh 10.")
        // Month first, which this provider never prints.
        assertUnknown("TEST0000001. Ksh 100 sent to JANE EXAMPLE 0700000012 on 11/28/26 at 1:14 PM. Fee: Ksh 0 Bal: Ksh 10.")
        // Trailing text the template does not have.
        assertUnknown("TEST0000001. You have received Ksh 2,000 from JANE EXAMPLE on 28/11/26 1:14 PM. Bal: Ksh 3,000. Reply YES")
    }

    // ---- Garbage ----

    @Test
    fun `garbage is unknown, quickly, and never throws`() {
        val longSend = "TEST0000001. Ksh 1,250 sent to " + "A ".repeat(10_000)
        val inputs = listOf(
            "",
            " ",
            "x".repeat(20_000),
            "9".repeat(20_000),
            "TEST0000001. Ksh " + "1,".repeat(9_000),
            longSend,
            "TEST0000001. Ksh 100 paid to " + "account ".repeat(2_400),
            "TEST0000001. Ksh 100 paid to " + "x".repeat(1_900) + " account 1 on 01/01/26 1:00 PM",
            // Cyrillic look-alike letters and full-width digits.
            "TЕST0000001. Ksh 1,250 sеnt to JANE EXAMPLE 0700000012 on 28/11/26 at 1:14 PM. Fee: Ksh 13 Bal: Ksh 10.",
            "TEST0000001. Ksh １,２５０ sent to JANE EXAMPLE 0700000012 on 28/11/26 at 1:14 PM. Fee: Ksh 13 Bal: Ksh 10.",
            "Congratulations! You have received KЕS 20 in your BONUS wallet.",
            "\u0000￿\uD800",
        )
        // Compile the patterns before timing anything.
        parse("warm up")
        for (input in inputs) {
            // CPU time, so a busy machine cannot fail it; catastrophic backtracking would take seconds.
            val (outcome, elapsedMs) = CpuTime.measure { parse(input) }
            assertIs<Outcome.Unknown>(outcome)
            assertTrue(elapsedMs < 100, "took $elapsedMs ms on an input of ${input.length} characters")
        }
    }

    // ---- Review fixes ----

    private fun send(id: String = "TEST0000001", amount: String = "100", date: String = "01/02/26 at 1:00 PM") =
        "$id. Ksh $amount sent to JANE EXAMPLE 0700000001 on $date. Fee: Ksh 0 Bal: Ksh 100."

    @Test
    fun `a credit from a bonus wallet or a reversal is never income`() {
        val bodies = listOf(
            "TEST0000001. You have received Ksh 20 from BONUS wallet on 28/11/26 1:14 PM. Bal: Ksh 3,000.",
            "TEST0000001. You have received Ksh 500 from Airtel Money Reversal on 28/11/26 1:14 PM. Bal: Ksh 3,000.",
            "TEST0000001. You have received Ksh 500 from REVERSED PAYMENT on 28/11/26 1:14 PM. Bal: Ksh 3,000.",
        )
        for (body in bodies) assertTrue(parse(body) !is Outcome.Event, "a bonus or reversal must never be read as a receipt")
    }

    @Test
    fun `hour zero is never a 12-hour time`() {
        assertUnknown(send(date = "15/06/26 at 0:30 AM"))
        assertUnknown(send(date = "15/06/26 at 0:00 PM"))
        assertUnknown(send(date = "15/06/26 at 13:00 AM"))
        // Hour zero is fine on a 24-hour clock.
        assertEquals(LocalDateTime.of(2026, 6, 15, 0, 30), event(send(date = "15/06/26 0:30")).printedTime)
    }

    @Test
    fun `a year outside this century is unknown`() {
        assertUnknown(send(date = "01/01/0026 at 1:00 PM"))
        assertUnknown(send(date = "01/01/1999 at 1:00 PM"))
        assertUnknown(send(date = "01/01/2100 at 1:00 PM"))
        assertEquals(LocalDateTime.of(2099, 1, 1, 13, 0), event(send(date = "01/01/2099 at 1:00 PM")).printedTime)
        assertEquals(LocalDateTime.of(2000, 1, 1, 13, 0), event(send(date = "01/01/00 at 1:00 PM")).printedTime)
    }

    @Test
    fun `look-alike letters in an ID or currency position are unknown`() {
        // Case-insensitive matching folds the long s onto s and the Kelvin sign onto K.
        assertUnknown(send(id = "TE\u017FT0000001"))
        assertUnknown(send().replace("Ksh 100 sent", "\u212Ash 100 sent"))
        // A non-ASCII letter in a name is fine.
        assertEquals("JOSÉ EXAMPLE", event(send().replace("JANE EXAMPLE", "JOSÉ EXAMPLE")).counterpartyName)
    }

    @Test
    fun `an ID is six to twenty letters or digits`() {
        assertUnknown(send(id = "TEST1"))
        assertEquals("TEST01", event(send(id = "TEST01")).primaryId)
        assertEquals("TEST0000000000000001", event(send(id = "TEST0000000000000001")).primaryId)
        assertUnknown(send(id = "TEST00000000000000001"))
    }

    @Test
    fun `a receipt may leave out You have`() {
        val e = event("TEST0000001. Received Ksh 2,000 from JANE EXAMPLE on 28/11/26 1:14 PM. Bal: Ksh 3,000.")
        assertCommon(e, "airtel.received", EventKind.RECEIPT)
        assertEquals(ksh(2000), e.amount)
    }

    @Test
    fun `a time may carry seconds and the year may be followed by a comma`() {
        assertEquals(LocalDateTime.of(2026, 11, 28, 13, 14), event(send(date = "28/11/26 at 1:14:05 PM")).printedTime)
        assertEquals(LocalDateTime.of(2026, 11, 28, 13, 14), event(send(date = "28/11/26, 1:14 PM")).printedTime)
        assertEquals(LocalDateTime.of(2026, 11, 28, 13, 14), event(send(date = "28/11/2026, at 13:14")).printedTime)
    }

    @Test
    fun `an overlong message is not read even when its words would match`() {
        val padded = send().replace(" sent to", " ".repeat(2_100) + "sent to")
        val outcome = parse(padded)
        assertIs<Outcome.Unknown>(outcome)
        assertEquals("TooLong", outcome.failure?.errorType)
        assertIs<Outcome.Event>(parse(send().replace(" sent to", " ".repeat(1_800) + "sent to")))
    }

    @Test
    fun `a zero amount is not money`() {
        assertUnknown(send(amount = "0"))
        assertUnknown(send(amount = "0.00"))
        assertUnknown("TEST0000001 Successful. Airtime top up for line 0700000012 of Ksh 0 is successful. Bal: Ksh 351.")
    }

    @Test
    fun `declined or failed wording is never a completed event`() {
        assertUnknown("TEST0000001. Ksh 450 paid to EXAMPLE SHOP declined account 123456 on 28/11/2026 13:05 Fee Ksh 0 Bal:Ksh 2,000.")
        assertUnknown("TEST0000001 Confirmed. Ksh 500 successfully paid to EXAMPLE failed payment on 28/11/26 at 7:02 PM. Fee: Ksh 0 Bal: Ksh 1,500.")
        assertUnknown("TEST0000001. Ksh 100 sent to UNSUCCESSFUL TRANSFER 0700000001 on 01/02/26 at 1:00 PM. Fee: Ksh 0 Bal: Ksh 100.")
    }
}

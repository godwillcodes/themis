package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.testing.CpuTime
import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.TemplateId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PesaLinkParserTest {

    private val parser = PesaLinkParser()
    private val keyMaker = KeyMaker("an-example-secret-of-enough-length".toByteArray())

    private val tail = " Ambia HR atume salo Direct from bank, 12/5, EXAMPLE APP-NOW." +
        " Download receipt here: https://r.pesalink.co.ke/r?=AbCdEfGh"

    private fun message(body: String) = RawMessage("PesaLink", 1_800_000_000_000, 1_799_999_990_000, Direction.INBOUND, body)

    private fun parse(body: String) = message(body).let { parser.parse(it, keyMaker.messageKey(it)) }

    private fun event(body: String): ParsedEvent {
        val outcome = parse(body)
        assertIs<Outcome.Event>(outcome)
        return outcome.event
    }

    private fun assertEvidence(
        event: ParsedEvent,
        body: String,
        template: String,
        kind: EventKind,
        amount: Money,
        name: String,
    ) {
        assertEquals(keyMaker.messageKey(message(body)), event.messageKey)
        assertEquals(Provider.PESALINK, event.provider)
        assertEquals(TemplateId(template), event.template)
        assertEquals(1, event.parserVersion)
        assertEquals(kind, event.kind)
        assertEquals(EventStatus.COMPLETED, event.status)
        assertEquals(amount, event.amount)
        assertNull(event.fee)
        assertNull(event.balanceAfter)
        assertEquals(name, event.counterpartyName)
        assertNull(event.counterpartyNumber)
        // A received notice names the owner's own account and bank, which are not the other side.
        val received = kind == EventKind.EVIDENCE_RECEIVED
        assertEquals(if (received) null else "****0000", event.accountReference)
        assertEquals(if (received) null else "EXAMPLE BANK", event.counterpartyInstitution)
        assertNull(event.location)
        assertNull(event.countryCode)
        assertNull(event.primaryId)
        assertNull(event.secondaryId)
        assertNull(event.printedTime)
        assertEquals(1_799_999_990_000, event.sentAtMs)
        assertEquals(1_800_000_000_000, event.receivedAtMs)
        assertNoReceiptLink(event)
    }

    private fun assertNoReceiptLink(event: ParsedEvent) {
        val strings = listOf(
            event.counterpartyName, event.counterpartyNumber, event.accountReference,
            event.location, event.countryCode, event.primaryId, event.secondaryId, event.counterpartyInstitution,
        )
        assertFalse(strings.any { it != null && ("AbCdEfGh" in it || "pesalink.co.ke" in it || "http" in it) })
    }

    @Test
    fun `a sent notice with a full stop after the account is evidence of money sent`() {
        val body = "KES 1,000 sent to JANE MARY EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail"
        assertEvidence(event(body), body, "pesalink.sent", EventKind.EVIDENCE_SENT, Money(100_000), "JANE MARY EXAMPLE")
    }

    @Test
    fun `a sent notice without a full stop after the account is read the same way`() {
        val body = "KES 1,000 sent to JANE EXAMPLE A/C ****0000 EXAMPLE BANK na Pesalink.$tail"
        assertEvidence(event(body), body, "pesalink.sent", EventKind.EVIDENCE_SENT, Money(100_000), "JANE EXAMPLE")
    }

    @Test
    fun `a sent notice with cents and a large amount`() {
        val body = "KES 25,000.50 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail"
        assertEvidence(event(body), body, "pesalink.sent", EventKind.EVIDENCE_SENT, Money(2_500_050), "JANE EXAMPLE")
    }

    @Test
    fun `a received notice with a title has the title removed from the name`() {
        for (title in listOf("Mr.", "Mrs.", "Ms.", "Dr.", "Miss", "Mr")) {
            val body = "KES 2,000 received from $title JANE EXAMPLE into A/C ****0000. EXAMPLE BANK na Pesalink.$tail"
            assertEvidence(event(body), body, "pesalink.received", EventKind.EVIDENCE_RECEIVED, Money(200_000), "JANE EXAMPLE")
        }
    }

    @Test
    fun `a received notice without a title`() {
        val body = "KES 2,000 received from JANE EXAMPLE into A/C ****0000 EXAMPLE BANK na Pesalink.$tail"
        assertEvidence(event(body), body, "pesalink.received", EventKind.EVIDENCE_RECEIVED, Money(200_000), "JANE EXAMPLE")
    }

    @Test
    fun `a notice that ends right after the fixed part is still read`() {
        val body = "KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink."
        assertEvidence(event(body), body, "pesalink.sent", EventKind.EVIDENCE_SENT, Money(100_000), "JANE EXAMPLE")
    }

    @Test
    fun `near misses are unknown`() {
        val nearMisses = listOf(
            "KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink",
            "KES 1,000 sent to JANE EXAMPLE ****0000. EXAMPLE BANK na Pesalink.$tail",
            "KES 1,000 sent to JANE EXAMPLE A/C 0000. EXAMPLE BANK na Pesalink.$tail",
            "KES 1,00 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail",
            "KES 01,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail",
            "USD 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail",
            "KES 1,000 sent to A/C ****0000. EXAMPLE BANK na Pesalink.$tail",
            "KES 1,000 received from JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail",
            "KES 1,000 moved to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail",
            "Your Pesalink transfer of KES 1,000 failed.",
            "Prefix KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail",
        )
        for (body in nearMisses) assertIs<Outcome.Unknown>(parse(body))
    }

    @Test
    fun `garbage is unknown and quick`() {
        val inputs = listOf(
            "",
            " ",
            "x".repeat(20_000),
            "KES 1,000 sent to " + "A".repeat(20_000),
            "KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink. " + "a".repeat(20_000),
            "KES 1 sent to " + "A ".repeat(280),
            "KES 1 received from " + "Mr. ".repeat(140),
            "KES 1 sent to JANE A/C ****0000 " + "B ".repeat(280),
            "KES ١٬٠٠٠ sent to ДЖЕЙН A/C ****0000. БАНК na Pesalink.",
            "KES 1,000 sent to JANE\u0000EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.",
            "💸".repeat(5_000),
            "\uD800",
        )
        parse("warm up")
        for (body in inputs) {
            // CPU time, so a busy machine cannot fail it; catastrophic backtracking would take seconds.
            val (outcome, elapsedMs) = CpuTime.measure { parse(body) }
            assertIs<Outcome.Unknown>(outcome)
            assertTrue(elapsedMs < 100, "took $elapsedMs ms")
        }
    }

    @Test
    fun `the parser claims the pesalink sender`() {
        assertEquals(setOf("pesalink"), parser.senders)
        assertEquals(1, parser.version)
    }

    @Test
    fun `a received notice keeps the owner's own account and bank out of the counterparty fields`() {
        val e = event("KES 2,000 received from JANE EXAMPLE into A/C ****0000. EXAMPLE BANK na Pesalink.$tail")
        assertEquals("JANE EXAMPLE", e.counterpartyName)
        assertNull(e.accountReference, "the account a received notice names is the owner's own")
        assertNull(e.counterpartyInstitution, "the bank a received notice names is the owner's own")
        // On a sent notice both belong to the recipient and are kept.
        val sent = event("KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail")
        assertEquals("****0000", sent.accountReference)
        assertEquals("EXAMPLE BANK", sent.counterpartyInstitution)
    }

    @Test
    fun `declined or failed wording is never evidence`() {
        val bodies = listOf(
            "KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink. Transaction failed, funds reversed.",
            "KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink. Transaction failed.$tail",
            "KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink. Declined.$tail",
            "KES 1,000 received from JANE EXAMPLE into A/C ****0000. EXAMPLE BANK na Pesalink. Unsuccessful.$tail",
        )
        for (body in bodies) assertTrue(parse(body) !is Outcome.Event, "a failed transfer must never be evidence")
    }

    @Test
    fun `text after the fixed part must end with the receipt link`() {
        assertIs<Outcome.Unknown>(parse("KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink. Reply STOP to opt out."))
        // The tail must be separated from the fixed part.
        assertIs<Outcome.Unknown>(parse("KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.Download receipt here: https://r.pesalink.co.ke/r?=AbCdEfGh"))
        assertIs<Outcome.Event>(parse("KES 1,000 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink. Download receipt here: https://r.pesalink.co.ke/r?=AbCdEfGh"))
    }

    @Test
    fun `runs of spaces inside a name or bank are collapsed`() {
        val body = "KES 1,000 sent to JANE  EXAMPLE A/C ****0000. EXAMPLE   BANK na Pesalink.$tail"
        assertEvidence(event(body), body, "pesalink.sent", EventKind.EVIDENCE_SENT, Money(100_000), "JANE EXAMPLE")
    }

    @Test
    fun `an overlong notice is refused before it is read`() {
        val name = "JANE" + " EXAMPLE".repeat(9)
        val bank = "EXAMPLE" + " BANK".repeat(10)
        val longAd = " " + "Ad text ".repeat(37)
        val body = "KES 1,000 sent to $name A/C ****0000. $bank na Pesalink.$longAd" +
            "Download receipt here: https://r.pesalink.co.ke/r?=" + "A".repeat(170)
        // Every part is within its own bound, so only the overall limit refuses it.
        assertTrue(body.length > 600)
        val outcome = parse(body)
        assertIs<Outcome.Unknown>(outcome)
        assertEquals("TooLong", outcome.failure?.errorType)
    }

    @Test
    fun `a zero amount is not evidence`() {
        assertIs<Outcome.Unknown>(parse("KES 0 sent to JANE EXAMPLE A/C ****0000. EXAMPLE BANK na Pesalink.$tail"))
        assertIs<Outcome.Unknown>(parse("KES 0.00 received from JANE EXAMPLE into A/C ****0000. EXAMPLE BANK na Pesalink.$tail"))
    }
}

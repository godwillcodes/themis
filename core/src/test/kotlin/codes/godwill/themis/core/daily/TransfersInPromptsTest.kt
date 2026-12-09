package codes.godwill.themis.core.daily

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.categories.isNewRecipient
import codes.godwill.themis.core.categories.newRecipients
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.OwnerDecisions
import codes.godwill.themis.core.engine.Treatment
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The ride question and the daily update read the engine's treatment: a move the engine pairs as one
 * between the owner's own accounts is never spending, never a new recipient, and never makes a later
 * stranger look known. Synthetic names, numbers and amounts only.
 */
class TransfersInPromptsTest {

    private val engine = LedgerEngine()
    private val mine = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000", names = listOf("JANE EXAMPLE"))
    private val base: LocalDateTime = LocalDateTime.of(2026, 11, 10, 10, 0)
    private fun at(minute: Long): LocalDateTime = base.plusMinutes(minute)
    private fun ms(minute: Long): Long = at(minute).atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(whole: Long) = Money(whole * 100)

    private fun debit(k: String, amount: Long, minute: Long) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.ABSA, template = TemplateId("absa.account_debit"), parserVersion = 2,
        kind = EventKind.ACCOUNT_DEBIT, amount = kes(amount), accountReference = "XX0000", sentAtMs = ms(minute), receivedAtMs = ms(minute) + 2_000,
    )

    private fun receipt(k: String, amount: Long, id: String, minute: Long, from: String) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.AIRTEL_MONEY, template = TemplateId("airtel.received"), parserVersion = 1,
        kind = EventKind.RECEIPT, amount = kes(amount), counterpartyName = from,
        primaryId = id, printedTime = at(minute), sentAtMs = ms(minute) + 20_000, receivedAtMs = ms(minute) + 25_000,
    )

    private fun send(k: String, amount: Long, id: String, minute: Long, to: String, number: String) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.AIRTEL_MONEY, template = TemplateId("airtel.sent"), parserVersion = 1,
        kind = EventKind.SEND_TO_PERSON, amount = kes(amount), counterpartyName = to, counterpartyNumber = number,
        primaryId = id, printedTime = at(minute), sentAtMs = ms(minute) + 20_000, receivedAtMs = ms(minute) + 25_000,
    )

    private fun Ledger.of(k: String) = entries.single { MessageKey(k) in it.messageKeys }

    @Test
    fun `a move between own accounts is not spending today, and a send to a stranger after it is still new`() {
        // Absa to Airtel Money, KSh 5,030 out with the bank's charge inside, KSh 5,000 in "from JANE EXAMPLE"
        // (the owner); then KSh 400 to a stranger.
        val ledger = engine.build(
            listOf(debit("d", 5_030, 0), receipt("r", 5_000, "TEST0000001", 1, "JANE EXAMPLE"), send("s", 400, "TEST0000002", 30, "JOHN DRIVER", "0700000050")),
            mine, EngineSettings(), OwnerDecisions(),
        )
        assertEquals(Treatment.TRANSFER, ledger.of("d").treatment)
        assertEquals(Treatment.TRANSFER, ledger.of("r").treatment)
        assertFalse(isNewRecipient(ledger.of("d"), ledger.entries))
        assertFalse(isNewRecipient(ledger.of("r"), ledger.entries))
        val stranger = ledger.of("s")
        assertTrue(isNewRecipient(stranger, ledger.entries))
        assertEquals(setOf(stranger.key), newRecipients(ledger.entries))

        // The daily update counts the stranger and the bank's KSh 30 charge as money out the same way the
        // month does, never the KSh 5,000 moved.
        val update = dailyUpdate(ledger, ms(60))
        assertTrue(update.spent.minorUnits < kes(5_000).minorUnits, "a transfer counted as spending")
        assertTrue(update.biggest?.key == stranger.key, "the biggest is the stranger, not the move")
    }

    @Test
    fun `a send the owner confirms was to their own account is never a ride question nor spending`() {
        val out = send("s", 1_000, "TEST0000003", 0, "JANE EXAMPLE", "0700000099")
        val events = listOf(out, ParsedEvent(
            messageKey = MessageKey("c"), provider = Provider.ABSA, template = TemplateId("absa.account_credit"), parserVersion = 2,
            kind = EventKind.ACCOUNT_CREDIT, amount = kes(1_000), accountReference = "XX0000", sentAtMs = ms(2), receivedAtMs = ms(2) + 2_000,
        ))
        val plain = engine.build(events, mine.copy(names = emptyList()), EngineSettings(), OwnerDecisions())
        val outKey = plain.of("s").key
        val inKey = plain.of("c").key
        val decided = engine.build(events, mine.copy(names = emptyList()), EngineSettings(), OwnerDecisions(confirmedTransfers = setOf(outKey to inKey)))
        assertEquals(Treatment.TRANSFER, decided.of("s").treatment)
        assertFalse(isNewRecipient(decided.of("s"), decided.entries))
        assertTrue(decided.of("s").key !in newRecipients(decided.entries))
        assertEquals(Money(0), dailyUpdate(decided, ms(10)).spent)
    }

}

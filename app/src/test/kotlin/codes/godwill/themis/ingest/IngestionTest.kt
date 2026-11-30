package codes.godwill.themis.ingest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.SenderParser
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.parsers.AbsaParser
import codes.godwill.themis.core.parsers.Parsers
import codes.godwill.themis.data.MessageText
import codes.godwill.themis.data.ReviewEntry
import codes.godwill.themis.data.db.OutcomeKind
import codes.godwill.themis.data.db.load
import codes.godwill.themis.data.db.toEvent
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Fixtures.absaCard
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.SoftwareWrapper
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.testing.dump
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class IngestionTest {

    private lateinit var h: Harness

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
    }

    @After
    fun tearDown() = h.close()

    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)

    /** A small inbox: two Airtel sends, an Absa card debit, an unknown Absa message, and noise the app must never load. */
    private fun seedInbox(): Map<String, Long> = mapOf(
        "send1" to h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0 - 5_000),
        "send2" to h.provider.add("AIRTELMONEY", airtelSend(2, 200, 700, time = "2:00 PM"), t0 + 3_600_000, t0 + 3_595_000),
        "card" to h.provider.add("AbsaBank", absaCard(), t0 + 7_200_000),
        "unknown" to h.provider.add("absabank", Fixtures.UNKNOWN_ABSA, t0 + 10_800_000),
        "otherSender" to h.provider.add("0700000050", "JANE EXAMPLE says hello", t0),
        "outbound" to h.provider.add("AbsaBank", "a message the owner sent", t0, type = 2),
    )

    private fun scan(trigger: ScanTrigger = ScanTrigger.MANUAL) = runBlocking { h.ingestor.scan(trigger) }

    private fun airtelKey(n: Int) = TransactionKey.ofAirtelId("TEST00000${n.toString().padStart(2, '0')}")

    @Test
    fun `the inbox query filters senders and direction in SQL and projects only five columns`() {
        seedInbox()
        assertEquals(ScanResult.Kind.OK, scan().kind)

        val (projection, selection) = h.provider.queries.single()
        assertEquals(listOf("_id", "address", "date", "date_sent", "body"), projection)
        assertTrue(selection!!.startsWith("lower(trim(address, ${TelephonyInbox.TRIMMED})) IN (?,?,?,?) AND type = ?"))

        val senders = h.database.dump().getValue("messages").map { it.substringAfter("|sender=").substringBefore("|") }
        assertEquals(4, senders.size, "two sends, a card debit and an unknown message")
        assertEquals(setOf("airtelmoney", "absabank"), senders.toSet())
    }

    @Test
    fun `a rescan gives an identical database`() {
        seedInbox()
        assertEquals(ScanResult.Kind.OK, scan().kind)
        // The scan status row says what the latest scan found, so it differs after the first scan only.
        val first = h.database.dump().filterKeys { it != "scan_status" }
        val second = scan()
        assertEquals(ScanResult.Kind.OK, second.kind)
        assertEquals(0, second.messagesNew)
        val afterSecond = h.database.dump()
        assertEquals(first, afterSecond.filterKeys { it != "scan_status" })
        assertEquals(ScanResult.Kind.OK, scan().kind)
        assertEquals(afterSecond, h.database.dump(), "every table, the status included")
        // And again after the app is "reopened": a fresh ingestor over the same database and secret.
        assertEquals(ScanResult.Kind.OK, runBlocking { h.withParsers(Parsers.all()).ingestor.scan(ScanTrigger.MANUAL) }.kind)
        assertEquals(afterSecond, h.database.dump())
        assertEquals(3, first.getValue("ledger_entries").size)
    }

    @Test
    fun `no message text is stored anywhere`() {
        seedInbox()
        scan()
        val everything = h.database.dump().values.flatten().joinToString("\n")
        for (body in listOf(airtelSend(1, 100, 900), absaCard(), Fixtures.UNKNOWN_ABSA, "JANE EXAMPLE says hello", "a message the owner sent")) {
            assertFalse(everything.contains(body), "a body was stored")
        }
        assertFalse(everything.contains("example statement"), "part of the unknown message was stored")
    }

    @Test
    fun `the text is passed through untouched so the key matches the exact stored text`() {
        val body = "  " + airtelSend(3, 50, 950) + " \n"
        h.provider.add("AirtelMoney", body, t0, t0 - 1_000)
        scan()
        val secret = h.graph.secrets.secret()
        val expected = KeyMaker(secret).messageKey(RawMessage("AirtelMoney", t0, t0 - 1_000, Direction.INBOUND, body))
        val trimmed = KeyMaker(secret).messageKey(RawMessage("AirtelMoney", t0, t0 - 1_000, Direction.INBOUND, body.trim()))
        val stored = h.database.dump().getValue("messages").map { it.substringAfter("message_key=").substringBefore("|") }
        assertEquals(listOf(expected.value), stored)
        assertNotEquals(trimmed, expected)
    }

    @Test
    fun `deleting a message from the phone keeps its transaction and labels`() {
        val ids = seedInbox()
        scan()
        val cardKey = runBlocking { h.database.ledger().allEntries() }.single { it.entry.account == "ABSA" }.entry.txKey
            .let { TransactionKey.restore(it) }
        runBlocking {
            h.repository.addLabel(cardKey, "lunch")
            h.repository.setCategory(cardKey, "Food")
        }
        val before = runBlocking { h.database.ledger().load() }

        h.provider.remove(ids.getValue("card"))
        h.provider.remove(ids.getValue("send1"))
        assertEquals(ScanResult.Kind.OK, scan().kind)

        assertEquals(before, runBlocking { h.database.ledger().load() })
        val entry = runBlocking { h.repository.entry(cardKey).first() }!!
        assertEquals(setOf("lunch"), entry.edits.labels)
        assertEquals("Food", entry.edits.category)
        // The text is gone from the phone, so it can no longer be shown, but the record stays.
        val message = entry.entry.messageKeys.single()
        assertEquals(MessageText.Gone, runBlocking { h.repository.readMessageText(message) })
    }

    @Test
    fun `after a parser update an unknown message becomes a transaction, a corrected template changes the amount, and labels survive`() {
        val v1 = listOf(WrongAirtelAmounts(version = 1), HidesAbsaCards(version = 1)) + Parsers.all().filter { it.senders != setOf("airtelmoney") && it.senders != setOf("absabank") }
        val old = h.withParsers(v1)
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0 - 5_000)
        h.provider.add("AbsaBank", absaCard(), t0 + 7_200_000)
        assertEquals(ScanResult.Kind.OK, runBlocking { old.ingestor.scan(ScanTrigger.MANUAL) }.kind)

        val before = runBlocking { old.database.ledger().load() }
        assertEquals(1, before.entries.size, "the card debit is unknown to version 1")
        assertEquals(Money(100 * 100 * 10), before.entries.single().amount, "version 1 misreads the amount")
        val unknown = runBlocking { old.repository.reviewItems().first() }.filterIsInstance<ReviewEntry.UnknownMessage>().single()
        runBlocking {
            old.repository.addLabel(airtelKey(1), "rent share")
            old.repository.setNote(airtelKey(1), "for JANE")
        }

        // Version 2 of both parsers: the real ones.
        val updated = h.withParsers(listOf(WrongAirtelAmounts(version = 2, correct = true), HidesAbsaCards(version = 2, hide = false)) +
            Parsers.all().filter { it.senders != setOf("airtelmoney") && it.senders != setOf("absabank") })
        val result = runBlocking { updated.ingestor.scan(ScanTrigger.MANUAL) }
        assertEquals(ScanResult.Kind.OK, result.kind)
        assertEquals(2, result.messagesReread)

        val after = runBlocking { updated.database.ledger().load() }
        assertEquals(2, after.entries.size)
        assertEquals(Money(100 * 100), after.entries.single { it.key == airtelKey(1) }.amount)
        val card = after.entries.single { it.key != airtelKey(1) }
        assertEquals(setOf(unknown.message.key), card.messageKeys, "the once-unknown message is now the card debit")
        val message = runBlocking { updated.database.messages().byKey(unknown.message.key.value) }!!
        assertEquals(OutcomeKind.EVENT.name, message.outcome)
        assertEquals(2, message.parserVersion)
        assertTrue(runBlocking { updated.repository.reviewItems().first() }.none { it is ReviewEntry.UnknownMessage })

        val edits = runBlocking { updated.repository.entry(airtelKey(1)).first() }!!.edits
        assertEquals(setOf("rent share"), edits.labels)
        assertEquals("for JANE", edits.note)
    }

    @Test
    fun `a parser update does not re-read a message that has left the inbox, and keeps its transaction`() {
        val v1 = listOf(WrongAirtelAmounts(version = 1)) + Parsers.all().filter { it.senders != setOf("airtelmoney") }
        val id = h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0 - 5_000)
        runBlocking { h.withParsers(v1).ingestor.scan(ScanTrigger.MANUAL) }
        h.provider.remove(id)
        val updated = h.withParsers(listOf(WrongAirtelAmounts(version = 2, correct = true)) + Parsers.all().filter { it.senders != setOf("airtelmoney") })
        val result = runBlocking { updated.ingestor.scan(ScanTrigger.MANUAL) }
        assertEquals(0, result.messagesReread)
        assertEquals(Money(100 * 100 * 10), runBlocking { h.database.ledger().load() }.entries.single().amount)
    }

    @Test
    fun `user edits survive a full rebuild and a change of the owner's accounts`() {
        seedInbox()
        scan()
        val key = airtelKey(2)
        runBlocking {
            h.repository.addLabel(key, "gift")
            h.repository.addLabel(key, "family")
            h.repository.removeLabel(key, "family")
            h.repository.setCategory(key, "Gifts")
            h.repository.setNote(key, "birthday")
            h.repository.markAsTransfer(key, false)
        }
        val editsBefore = h.database.dump().filterKeys { it.startsWith("edit_") }

        h.provider.clear()
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.rebuildLedger() }.kind)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.repository.setOwnIdentity(OwnIdentity(airtelNumber = "0700000099", absaEnding = "XX9999", names = listOf("JANE EXAMPLE"))) }.kind)
        assertEquals(ScanResult.Kind.OK, scan().kind)

        assertEquals(editsBefore, h.database.dump().filterKeys { it.startsWith("edit_") })
        val edits = runBlocking { h.repository.entry(key).first() }!!.edits
        assertEquals(setOf("gift"), edits.labels)
        assertEquals("Gifts", edits.category)
        assertEquals("birthday", edits.note)
        assertEquals(false, edits.markedAsTransfer)
    }

    @Test
    fun `the stored ledger equals the engine's ledger over the stored events`() {
        seedInbox()
        scan()
        val events = runBlocking { h.database.messages().allEvents() }.map { it.toEvent() }
        val expected = LedgerEngine().build(events, OwnIdentity(), codes.godwill.themis.core.engine.EngineSettings(asOfMs = h.clock.now))
        assertEquals(expected, runBlocking { h.database.ledger().load() })
    }

    @Test
    fun `a permission revoked mid-read changes nothing and does not crash`() {
        seedInbox()
        scan()
        val before = h.database.dump()
        h.provider.add("AirtelMoney", airtelSend(4, 10, 690, time = "3:00 PM"), t0 + 4 * 3_600_000)
        h.provider.failAfterRows = 2 to { SecurityException("revoked") }
        val result = scan()
        assertEquals(ScanResult.Kind.NO_PERMISSION, result.kind)
        assertEquals(before.filterKeys { it != "scan_status" }, h.database.dump().filterKeys { it != "scan_status" })
        assertEquals(ScanResult.Kind.NO_PERMISSION, runBlocking { h.repository.scanStatus().first() }.lastResult)
        // The next scan picks the new message up.
        assertEquals(1, scan().messagesNew)
    }

    @Test
    fun `no permission and provider errors are reported, not thrown`() {
        seedInbox()
        Harness.denySms()
        assertEquals(ScanResult.Kind.NO_PERMISSION, scan().kind)
        assertTrue(h.provider.queries.isEmpty(), "the provider is not even asked")
        Harness.grantSms()
        h.provider.failOnQuery = { IllegalStateException("provider down") }
        val failed = scan()
        assertEquals(ScanResult.Kind.PROVIDER_ERROR, failed.kind)
        assertEquals("IllegalStateException", failed.errorType)
        h.provider.failAfterRows = 1 to { android.database.sqlite.SQLiteException("disk") }
        assertEquals(ScanResult.Kind.PROVIDER_ERROR, scan().kind)
        assertTrue(h.database.dump().getValue("messages").isEmpty())
        assertEquals(ScanResult.Kind.OK, scan().kind)
    }

    @Test
    fun `an unknown message is stored as its key and read live from the inbox`() {
        val ids = seedInbox()
        scan()
        val unknown = runBlocking { h.repository.reviewItems().first() }.filterIsInstance<ReviewEntry.UnknownMessage>().single()
        val row = runBlocking { h.database.messages().byKey(unknown.message.key.value) }!!
        assertEquals(ids.getValue("unknown"), row.inboxId)
        assertNull(row.template)

        val text = runBlocking { h.repository.readMessageText(unknown.message.key) }
        assertIs<MessageText.Found>(text)
        assertEquals(Fixtures.UNKNOWN_ABSA, text.text)

        Harness.denySms()
        assertEquals(MessageText.NoPermission, runBlocking { h.repository.readMessageText(unknown.message.key) })
        Harness.grantSms()
        h.provider.remove(ids.getValue("unknown"))
        assertEquals(MessageText.Gone, runBlocking { h.repository.readMessageText(unknown.message.key) })
        // Still waiting for review, by key.
        assertTrue(runBlocking { h.repository.reviewItems().first() }.any { it is ReviewEntry.UnknownMessage })
    }

    @Test
    fun `the text of a message whose row id changed is still found, by time and key`() {
        val id = h.provider.add("absabank", Fixtures.UNKNOWN_ABSA, t0)
        scan()
        val key = runBlocking { h.repository.reviewItems().first() }.filterIsInstance<ReviewEntry.UnknownMessage>().single().message.key
        h.provider.remove(id)
        h.provider.add("absabank", "another unknown message", t0)
        h.provider.add("absabank", Fixtures.UNKNOWN_ABSA, t0)
        val text = runBlocking { h.repository.readMessageText(key) }
        assertIs<MessageText.Found>(text)
        assertEquals(Fixtures.UNKNOWN_ABSA, text.text)
    }

    @Test
    fun `a different key secret is refused instead of storing every message again`() {
        seedInbox()
        scan()
        val before = h.database.dump().filterKeys { it != "scan_status" }
        val other = Harness(
            context = h.context, provider = h.provider, folder = h.folder, clock = h.clock,
            secrets = MessageKeySecretStore(File(h.folder, "another-secret"), SoftwareWrapper()),
            database = h.database, identityStore = h.identityStore,
        )
        val result = runBlocking { other.ingestor.scan(ScanTrigger.APP_OPEN) }
        assertEquals(ScanResult.Kind.KEY_UNAVAILABLE, result.kind)
        assertEquals("KeyFingerprintMismatch", result.errorType)
        assertEquals(before, h.database.dump().filterKeys { it != "scan_status" })
    }

    @Test
    fun `entries for a month follow Nairobi time`() {
        // 23:30 on 31 January in Nairobi is 20:30 UTC: January, not February.
        h.provider.add("AirtelMoney", "TEST0000010. Ksh 10 sent to JANE EXAMPLE 0700000010 on 31/01/26 at 11:30 PM. Fee: Ksh 0 Bal: Ksh 90.",
            Fixtures.at(2026, 1, 31, 23, 30))
        h.provider.add("AirtelMoney", "TEST0000011. Ksh 10 sent to JANE EXAMPLE 0700000011 on 01/02/26 at 12:30 AM. Fee: Ksh 0 Bal: Ksh 80.",
            Fixtures.at(2026, 2, 1, 0, 30))
        scan()
        val january = runBlocking { h.repository.entriesForMonth(YearMonth.of(2026, 1)).first() }
        val february = runBlocking { h.repository.entriesForMonth(YearMonth.of(2026, 2)).first() }
        assertEquals(listOf(TransactionKey.ofAirtelId("TEST0000010")), january.map { it.entry.key })
        assertEquals(listOf(TransactionKey.ofAirtelId("TEST0000011")), february.map { it.entry.key })
    }

    @Test
    fun `the messages behind an entry are listed without text`() {
        seedInbox()
        scan()
        val behind = runBlocking { h.repository.messagesBehind(airtelKey(1)).first() }
        assertEquals(1, behind.size)
        assertEquals("airtel.send_to_person", behind.single().template)
        assertEquals(OutcomeKind.EVENT, behind.single().outcome)
        assertNotEquals(MessageKey(""), behind.single().key)
    }

    @Test
    fun `the scan status records the latest scan`() {
        seedInbox()
        h.clock.now = 1_900_000_000_000L
        scan(ScanTrigger.DAILY)
        val status = runBlocking { h.repository.scanStatus().first() }
        assertEquals(ScanResult.Kind.OK, status.lastResult)
        assertEquals(ScanTrigger.DAILY, status.trigger)
        assertEquals(4, status.messagesRead)
        assertEquals(4, status.messagesNew)
        assertEquals(1_900_000_000_000L, status.lastSuccessAtMs)
        assertFalse(status.running)
    }
}

/** Airtel Money, but version 1 reads every amount ten times too large. Version 2 delegates unchanged. */
private class WrongAirtelAmounts(override val version: Int, private val correct: Boolean = false) : SenderParser {
    private val real = Parsers.all().single { it.senders == setOf("airtelmoney") }
    override val senders = real.senders
    override fun parse(message: RawMessage, key: MessageKey): Outcome = when (val o = real.parse(message, key)) {
        is Outcome.Event -> Outcome.Event(
            o.event.copy(
                parserVersion = version,
                amount = if (correct) o.event.amount else o.event.amount?.let { Money(it.minorUnits * 10, it.currency) },
            ),
        )
        else -> o
    }
}

/** Absa, but version 1 does not know the card-debit template. */
private class HidesAbsaCards(override val version: Int, private val hide: Boolean = true) : SenderParser {
    private val real = AbsaParser()
    override val senders = real.senders
    override fun parse(message: RawMessage, key: MessageKey): Outcome = when (val o = real.parse(message, key)) {
        is Outcome.Event -> if (hide && o.event.template.value == "absa.card_debit") Outcome.Unknown() else Outcome.Event(o.event.copy(parserVersion = version))
        else -> o
    }
}

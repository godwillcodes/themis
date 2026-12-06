package codes.godwill.themis.ingest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.SenderParser
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerBuilder
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.OwnerDecisions
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.parsers.Parsers
import codes.godwill.themis.data.MessageText
import codes.godwill.themis.data.ReviewEntry
import codes.godwill.themis.data.db.OutcomeKind
import codes.godwill.themis.data.db.load
import codes.godwill.themis.data.db.ownerDecisions
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.absaCard
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.SoftwareWrapper
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.testing.dump
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Absa, but every message is unknown: an old parser. */
private class AbsaAllUnknown(override val version: Int) : SenderParser {
    override val senders = setOf("absabank")
    override fun parse(message: RawMessage, key: MessageKey): Outcome = Outcome.Unknown()
}

/** Absa, but a message with "one-time" in it is a code: a newer parser. */
private class AbsaKnowsOtp(override val version: Int) : SenderParser {
    override val senders = setOf("absabank")
    override fun parse(message: RawMessage, key: MessageKey): Outcome =
        if ("one-time" in message.body) Outcome.Sensitive(TemplateId("absa.otp")) else Outcome.Unknown()
}

/**
 * The third-eye review's findings on the data and ingestion layers, each as a sequence that
 * failed before its fix. Synthetic messages only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class ReviewFindingsTest {

    private lateinit var h: Harness

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
    }

    @After
    fun tearDown() = h.close()

    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val notAbsa = Parsers.all().filter { it.senders != setOf("absabank") }
    private val otp = "Your one-time PIN is 000000. Do not share it."
    private fun scan(harness: Harness = h) = runBlocking { harness.ingestor.scan(ScanTrigger.MANUAL) }
    private fun status() = runBlocking { h.database.status().current() }!!
    private fun otherSecrets(secrets: MessageKeySecretStore) = Harness(
        context = h.context, provider = h.provider, folder = h.folder, clock = h.clock,
        secrets = secrets, database = h.database, identityStore = h.identityStore,
    )

    // ---- 1. A one-time code is never shown -----------------------------------------------------

    @Test
    fun `a code stored as unknown by an older parser is not shown once the current parser knows it is sensitive`() {
        val v1 = h.withParsers(listOf(AbsaAllUnknown(1)) + notAbsa)
        h.provider.add("AbsaBank", otp, t0)
        assertEquals(ScanResult.Kind.OK, scan(v1).kind)
        val key = runBlocking { v1.repository.reviewItems().first() }.filterIsInstance<ReviewEntry.UnknownMessage>().single().message.key
        assertIs<MessageText.Found>(runBlocking { v1.repository.readMessageText(key) }, "version 1 does not know it is a code")

        // The app is updated; no scan has run yet, so the stored row still says UNKNOWN.
        val v2 = h.withParsers(listOf(AbsaKnowsOtp(2)) + notAbsa)
        assertEquals(MessageText.Gone, runBlocking { v2.repository.readMessageText(key) })
    }

    @Test
    fun `a sensitive message is stored without its inbox row and its text is never read back, whatever a later parser says`() {
        val v1 = h.withParsers(listOf(AbsaKnowsOtp(1)) + notAbsa)
        h.provider.add("AbsaBank", otp, t0)
        assertEquals(ScanResult.Kind.OK, scan(v1).kind)
        val key = v1.ingestor.keyOf(RawMessage("AbsaBank", t0, null, Direction.INBOUND, otp))!!
        val row = runBlocking { h.database.messages().byKey(key) }!!
        assertEquals(OutcomeKind.SENSITIVE.name, row.outcome)
        assertNull(row.inboxId, "no pointer back to a code's row")
        assertEquals(MessageText.Gone, runBlocking { v1.repository.readMessageText(MessageKey(key)) })

        // A later parser that no longer recognises the code does not make it readable either.
        val v2 = h.withParsers(listOf(AbsaAllUnknown(2)) + notAbsa)
        assertEquals(MessageText.Gone, runBlocking { v2.repository.readMessageText(MessageKey(key)) })
    }

    // ---- 2. Key secret failures never escape a scan --------------------------------------------

    @Test
    fun `a keystore failure of any type is KEY_UNAVAILABLE and the status is not left running`() {
        val failing = object : SecretWrapper {
            override fun wrap(plain: ByteArray): SecretWrapper.Wrapped = throw java.security.ProviderException("keystore busy")
            override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray = throw IllegalStateException()
        }
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        val other = otherSecrets(MessageKeySecretStore(File(h.folder, "s2"), failing))
        val result = scan(other)
        assertEquals(ScanResult.Kind.KEY_UNAVAILABLE, result.kind)
        assertEquals("KeySecretUnavailable", result.errorType)
        assertFalse(status().running)
        assertEquals("KEY_UNAVAILABLE", status().result)
        assertTrue(h.database.dump().getValue("messages").isEmpty())
    }

    @Test
    fun `a secret folder that cannot be written is KEY_UNAVAILABLE and the status is not left running`() {
        val blocker = File(h.folder, "not-a-folder").apply { writeText("") }
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        val other = otherSecrets(MessageKeySecretStore(File(blocker, "secret"), SoftwareWrapper()))
        assertEquals(ScanResult.Kind.KEY_UNAVAILABLE, scan(other).kind)
        assertFalse(status().running)
        assertEquals("KEY_UNAVAILABLE", status().result)
        val shown = runBlocking { other.repository.scanStatus().first() }
        assertTrue(shown.keyUnavailable)
        assertTrue(shown.lastFailed)
        assertEquals("KeySecretUnavailable", shown.lastErrorType)
    }

    @Test
    fun `stored messages without a fingerprint are refused under a secret that cannot be proved the same`() {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        assertEquals(ScanResult.Kind.OK, scan().kind)
        // A database from before fingerprints were stored, or one whose fingerprint row was lost.
        h.database.openHelper.writableDatabase.execSQL("DELETE FROM meta WHERE name = ?", arrayOf(Ingestor.META_KEY_FINGERPRINT))
        val before = h.database.dump().filterKeys { it != "scan_status" }
        val other = otherSecrets(MessageKeySecretStore(File(h.folder, "another"), SoftwareWrapper()))
        val result = scan(other)
        assertEquals(ScanResult.Kind.KEY_UNAVAILABLE, result.kind)
        assertEquals(before, h.database.dump().filterKeys { it != "scan_status" }, "nothing stored a second time under new keys")
    }

    // ---- 6. Edits are ordered by insertion, never by the phone's clock -------------------------

    @Test
    fun `the latest edit wins even when the phone clock moved backwards in between`() {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        scan()
        val key = TransactionKey.ofAirtelId("TEST0000001")
        h.clock.now = Fixtures.at(2027, 2, 1, 9, 0) // the phone clock a year ahead
        runBlocking { h.repository.setCategory(key, "first") }
        h.clock.now = Fixtures.at(2026, 2, 2, 9, 0) // corrected
        runBlocking { h.repository.setCategory(key, "second") }
        runBlocking { h.repository.setNote(key, "old note") }
        h.clock.now = Fixtures.at(2025, 1, 1, 0, 0) // and wrong the other way
        runBlocking { h.repository.setNote(key, "new note") }
        val edits = runBlocking { h.repository.entry(key).first() }!!.edits
        assertEquals("second", edits.category)
        assertEquals("new note", edits.note)
    }

    @Test
    fun `the decisions a rebuild reads put the latest answer last even when the clock moved back`() {
        val refund = TransactionKey.ofAirtelId("TEST0000003")
        val first = TransactionKey.ofAirtelId("TEST0000001")
        val second = TransactionKey.ofAirtelId("TEST0000002")
        h.clock.now = Fixtures.at(2027, 2, 1, 9, 0)
        runBlocking { h.repository.confirmRefundLink(refund, first, true) }
        h.clock.now = Fixtures.at(2026, 2, 2, 9, 0)
        runBlocking { h.repository.confirmRefundLink(refund, second, true) }
        val decisions = runBlocking { h.database.edits().ownerDecisions() }
        assertEquals(mapOf(refund to second), decisions.confirmedRefundLinks)
    }

    // ---- 9. Data-side survivors of the mutation run --------------------------------------------

    @Test
    fun `a category set on a settlement key survives the hold merge`() {
        // The settlement is read first; its hold arrives late, then the two merge under the hold's key.
        h.provider.add("AbsaBank", absaCard("KES100.00", "UBER TRIP help.uber.comNL"), t0 + 3_600_000)
        scan()
        val settlement = runBlocking { h.database.ledger().load() }.entries.single().key
        runBlocking { h.repository.setCategory(settlement, "transport.ride_hailing") }

        h.provider.add("AbsaBank", absaCard("KES100.00", "UBER * PENDING help.uber.comNL"), t0)
        assertEquals(ScanResult.Kind.OK, scan().kind)
        val merged = runBlocking { h.database.ledger().load() }.entries.single()
        assertTrue(settlement in merged.aliases, "the settlement key is now an alias of the hold")
        val view = runBlocking { h.repository.entry(merged.key).first() }!!
        assertEquals("transport.ride_hailing", view.edits.category)
        assertEquals("transport.ride_hailing", runBlocking { h.repository.edits().first() }.categoryOf(merged))
    }

    @Test
    fun `saying a one-sided transfer is not a transfer takes it out of review and counts it`() {
        runBlocking { h.repository.setOwnIdentity(OwnIdentity(airtelNumber = "0700000001")) }
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0) // to the owner's own number
        scan()
        fun items() = runBlocking { h.repository.reviewItems().first() }.filterIsInstance<ReviewEntry.Ledger>()
            .filter { it.item.reason == ReviewReason.ONE_SIDED_TRANSFER }
        val item = items().single()
        assertFalse(item.resolvedByOwner)
        val key = item.item.entries.single()
        runBlocking { h.repository.markAsTransfer(key, false) }
        // Changed in wave 2 (balances): "not a transfer" now reaches the engine, so the entry is the
        // spending it is and the engine raises no item for it.
        assertTrue(items().isEmpty())
        val entry = runBlocking { h.database.ledger().load() }.entries.single { it.key == key }
        assertEquals(codes.godwill.themis.core.engine.Treatment.SPENDING, entry.treatment)
    }

    @Test
    fun `two identical inbox rows are stored once`() {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        val result = scan()
        assertEquals(ScanResult.Kind.OK, result.kind)
        assertEquals(1, result.messagesNew)
        assertEquals(1, h.database.dump().getValue("messages").size)
    }

    @Test
    fun `a blank note clears the note`() {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        scan()
        val key = TransactionKey.ofAirtelId("TEST0000001")
        runBlocking { h.repository.setNote(key, "for JANE") }
        assertEquals("for JANE", runBlocking { h.repository.entry(key).first() }!!.edits.note)
        runBlocking { h.repository.setNote(key, "  \t ") }
        assertNull(runBlocking { h.repository.entry(key).first() }!!.edits.note)
    }

    // ---- 14. The SQL sender filter trims what the classifier trims -----------------------------

    @Test
    fun `a sender name padded with a tab or a no-break space is still read`() {
        h.provider.add("AirtelMoney\t", airtelSend(1, 100, 900), t0, t0)
        h.provider.add(" AirtelMoney" + ' ', airtelSend(2, 200, 700, time = "2:00 PM"), t0 + 3_600_000, t0 + 3_600_000)
        val result = scan()
        assertEquals(ScanResult.Kind.OK, result.kind)
        assertEquals(2, result.messagesNew)
        val senders = h.database.dump().getValue("messages").map { it.substringAfter("|sender=").substringBefore("|") }
        assertEquals(listOf("airtelmoney", "airtelmoney"), senders)
        assertEquals(2, runBlocking { h.database.ledger().load() }.entries.size)
    }

    // ---- 15. A cancelled scan says so ----------------------------------------------------------

    @Test
    fun `a scan cancelled between storing and rebuilding records CANCELLED and is not left running`() {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        val building = CountDownLatch(1)
        val release = CountDownLatch(1)
        val engine = object : LedgerBuilder {
            override fun build(events: List<ParsedEvent>, own: OwnIdentity, settings: EngineSettings, decisions: OwnerDecisions): Ledger {
                building.countDown()
                release.await(10, TimeUnit.SECONDS)
                return LedgerEngine().build(events, own, settings, decisions)
            }
        }
        val ingestor = Ingestor(h.database, TelephonyInbox(h.context), h.graph.secrets, { OwnIdentity() }, Parsers.all(), h.clock, engine)
        runBlocking {
            val job = launch(Dispatchers.IO) { ingestor.scan(ScanTrigger.MANUAL) }
            assertTrue(building.await(10, TimeUnit.SECONDS))
            job.cancel()
            release.countDown()
            job.join()
        }
        assertEquals(1, h.database.dump().getValue("messages").size, "the messages were stored")
        assertTrue(runBlocking { h.database.ledger().load() }.entries.isEmpty(), "the ledger was not replaced")
        assertEquals("CANCELLED", status().result)
        assertFalse(status().running)
        val shown = runBlocking { h.repository.scanStatus().first() }
        assertEquals(ScanResult.Kind.CANCELLED, shown.lastResult)
        assertTrue(shown.loading)
        assertFalse(shown.lastFailed)
        // The next scan finishes the work.
        assertEquals(ScanResult.Kind.OK, scan().kind)
        assertEquals(1, runBlocking { h.database.ledger().load() }.entries.size)
    }
}

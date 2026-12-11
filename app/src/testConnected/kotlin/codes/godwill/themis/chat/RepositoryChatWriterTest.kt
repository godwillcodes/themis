package codes.godwill.themis.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.chat.ActionKind
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.core.chat.WriteOutcome
import codes.godwill.themis.core.chat.WriteRequest
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.data.db.load
import codes.godwill.themis.data.db.ownerDecisions
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.airtelPay
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.testing.dump
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every change the chat can make, applied and undone through the app's own repositories. Synthetic messages only. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class RepositoryChatWriterTest {
    private lateinit var h: Harness
    private lateinit var writer: RepositoryChatWriter
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val february = YearMonth.of(2026, 2)
    private var n = 0

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        h.clock.now = LocalDateTime.of(2026, 2, 20, 12, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        writer = RepositoryChatWriter(h.graph.chatEdits, clock = h.clock, categoryName = { it })
        h.provider.add("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000, day = 1), t0)
        h.provider.add("AirtelMoney", airtelPay(12, "EXAMPLE SHOP", 300, 1700, day = 2), t0 + 86_400_000)
        h.provider.add("AirtelMoney", airtelPay(13, "EXAMPLE TRADERS", 200, 1500, day = 3), t0 + 2 * 86_400_000)
        h.provider.add("AirtelMoney", airtelSend(4, 500, 1000, day = 4), t0 + 3 * 86_400_000)
        scan()
    }

    @After
    fun tearDown() = h.close()

    private fun scan() = runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }
    private fun entries(): List<LedgerEntry> = runBlocking { h.database.ledger().load() }.entries
    private fun keysOf(name: String): List<TransactionKey> = entries().filter { it.counterpartyName == name }.map { it.key }
    private fun category(k: TransactionKey): CategoryId? = runBlocking { h.repository.monthCategories(february).first() }[k]
    private fun apply(r: WriteRequest): ChatAction = assertIs<WriteOutcome.Applied>(runBlocking { writer.apply(r, "a${n++}") }).action
    private fun undo(a: ChatAction) = assertTrue(runBlocking { writer.undo(a) })
    private fun edits(k: TransactionKey) = runBlocking { h.repository.edits().first() }.forEntry(entries().first { it.key == k })

    @Test
    fun `set_category labels the entries everywhere, and Undo puts back what each had`() {
        val shop = keysOf("EXAMPLE SHOP")
        // One of them already had a label of the owner's own: Undo must put exactly that back.
        runBlocking { h.repository.setCategory(shop[1], "food.eating_out") }
        val a = apply(WriteRequest.SetCategory(shop, "food.groceries"))
        assertEquals(ActionKind.LABEL, a.kind)
        assertEquals(2, a.count)
        shop.forEach { assertEquals(CategoryId("food.groceries"), category(it)) }
        undo(a)
        assertNull(runBlocking { h.graph.chatEdits.entryOverride(entries().first { it.key == shop[0] }) })
        assertEquals(CategoryId("food.eating_out"), category(shop[1]))
    }

    @Test
    fun `a ride is labelled as ride-hailing`() {
        val k = keysOf("EXAMPLE TRADERS")
        val a = apply(WriteRequest.SetCategory(k, "transport.ride_hailing", ride = true))
        assertEquals(ActionKind.RIDE, a.kind)
        assertEquals(CategoryId("transport.ride_hailing"), category(k.single()))
    }

    @Test
    fun `a category that cannot be chosen, or an entry no longer there, changes nothing`() {
        val before = h.database.dumpEdits()
        assertIs<WriteOutcome.Refused>(runBlocking { writer.apply(WriteRequest.SetCategory(keysOf("EXAMPLE SHOP"), "food.own_nothing"), "x") })
        assertIs<WriteOutcome.Refused>(runBlocking { writer.apply(WriteRequest.SetCategory(listOf(TransactionKey.restore("msg:gone")), "food.groceries"), "y") })
        assertIs<WriteOutcome.Refused>(runBlocking { writer.apply(WriteRequest.AddNote(TransactionKey.restore("msg:gone"), "x"), "z") })
        assertEquals(before, h.database.dumpEdits())
    }

    @Test
    fun `a rule for everyone at a merchant labels past and future payments, and Undo takes the rule away`() {
        val shop = keysOf("EXAMPLE SHOP")
        val a = apply(WriteRequest.SetCategoryForAll(CounterpartyId.merchant("example shop").value, null, shop, "food.groceries", includeFuture = true))
        assertEquals(ActionKind.RULE, a.kind)
        shop.forEach { assertEquals(CategoryId("food.groceries"), category(it)) }
        h.provider.add("AirtelMoney", airtelPay(14, "EXAMPLE SHOP", 100, 1600, day = 5), t0 + 4 * 86_400_000)
        scan()
        assertEquals(CategoryId("food.groceries"), category(keysOf("EXAMPLE SHOP").last()))
        undo(a)
        assertNull(runBlocking { h.graph.chatEdits.merchantRule(CounterpartyId.merchant("example shop").value) })
        assertTrue(keysOf("EXAMPLE SHOP").all { category(it)?.value != "food.groceries" })
    }

    @Test
    fun `a note, a transfer mark and a dismissal each undo to what was there`() {
        val k = keysOf("EXAMPLE TRADERS").single()
        runBlocking { h.repository.setNote(k, "the owner's note") }
        val note = apply(WriteRequest.AddNote(k, "Lunch"))
        assertEquals("Lunch", edits(k).note)
        undo(note)
        assertEquals("the owner's note", edits(k).note)

        val mark = apply(WriteRequest.MarkTransfer(listOf(k), true))
        assertEquals(true, edits(k).markedAsTransfer)
        undo(mark)
        assertNull(edits(k).markedAsTransfer)

        val dismiss = apply(WriteRequest.DismissReview("review-x"))
        assertTrue(runBlocking { h.graph.chatEdits.dismissed("review-x") })
        undo(dismiss)
        assertFalse(runBlocking { h.graph.chatEdits.dismissed("review-x") })
    }

    @Test
    fun `a balance is recorded with its time, and Undo takes away exactly that one`() {
        runBlocking { h.repository.setBalanceAnchor(Provider.ABSA, Money(100_000)) }
        val at = h.clock.now - 86_400_000
        val a = apply(WriteRequest.SetBalance(Provider.ABSA, Money(1_250_050), at))
        val anchors = runBlocking { h.database.edits().allBalanceAnchors() }
        assertEquals(2, anchors.size)
        assertEquals(at, anchors.last().atMs)
        undo(a)
        val left = runBlocking { h.database.edits().allBalanceAnchors() }
        assertEquals(listOf(100_000L), left.map { it.amountMinor })
    }

    @Test
    fun `a display name is set and cleared, never the printed name`() {
        val cp = CounterpartyId.merchant("example shop").value
        val a = apply(WriteRequest.RenameCounterparty(cp, "The corner shop"))
        assertEquals("The corner shop", runBlocking { h.graph.chatEdits.alias(cp) })
        assertTrue(entries().any { it.counterpartyName == "EXAMPLE SHOP" })
        undo(a)
        assertNull(runBlocking { h.graph.chatEdits.alias(cp) })
    }

    @Test
    fun `a new category can be used at once, and Undo deletes it`() {
        val a = apply(WriteRequest.CreateCategory("Pet food", "home"))
        val own = runBlocking { h.repository.categories.currentOwn() }.active.single()
        assertEquals("Pet food", own.name)
        val label = apply(WriteRequest.SetCategory(keysOf("EXAMPLE TRADERS"), own.id.value))
        // While a payment has it, taking the category away would unlabel the payment: refused, nothing changes.
        assertFalse(runBlocking { writer.undo(a) })
        assertEquals(own.id, category(keysOf("EXAMPLE TRADERS").single()))
        assertEquals(1, runBlocking { h.repository.categories.currentOwn() }.active.size)
        undo(label)
        undo(a)
        assertTrue(runBlocking { h.repository.categories.currentOwn() }.active.isEmpty())
    }

    @Test
    fun `Undo leaves alone what the owner changed since`() {
        val k = keysOf("EXAMPLE TRADERS").single()
        val label = apply(WriteRequest.SetCategory(listOf(k), "food.groceries"))
        runBlocking { h.repository.setCategory(k, "food.eating_out") }
        undo(label)
        assertEquals(CategoryId("food.eating_out"), category(k), "Undo wrote over the owner's own label")

        val note = apply(WriteRequest.AddNote(k, "Lunch"))
        runBlocking { h.repository.setNote(k, "Dinner with JANE EXAMPLE") }
        undo(note)
        assertEquals("Dinner with JANE EXAMPLE", edits(k).note)

        val cp = CounterpartyId.merchant("example shop").value
        val rename = apply(WriteRequest.RenameCounterparty(cp, "Corner shop"))
        runBlocking { h.graph.chatEdits.setAlias(cp, "My shop") }
        undo(rename)
        assertEquals("My shop", runBlocking { h.graph.chatEdits.alias(cp) })

        val rule = apply(WriteRequest.SetCategoryForAll(cp, null, keysOf("EXAMPLE SHOP"), "food.groceries", includeFuture = true))
        runBlocking { h.graph.chatEdits.setMerchantRule(cp, "home.household") }
        undo(rule)
        assertEquals("home.household", runBlocking { h.graph.chatEdits.merchantRule(cp) })
    }

    @Test
    fun `an action undone once is not undone again`() {
        val a = apply(WriteRequest.SetCategory(keysOf("EXAMPLE TRADERS"), "food.groceries"))
        undo(a)
        assertFalse(runBlocking { writer.undo(a.undone()) })
    }

    @Test
    fun `mark_ride stores what the ride question Yes stores, ride-hailing and ask each time for that person`() {
        val jane = entries().single { it.counterpartyName == "JANE EXAMPLE" }.key
        val a = apply(WriteRequest.SetCategory(listOf(jane), "transport.ride_hailing", ride = true))
        assertEquals(ActionKind.RIDE, a.kind)
        assertEquals(CategoryId("transport.ride_hailing"), category(jane))
        // The same as onRide in the app and "Yes, a ride" on the notification.
        assertEquals(codes.godwill.themis.core.categories.PersonMode.ASK_EACH_TIME, runBlocking { h.repository.personModeFor(jane).first() })
        undo(a)
        assertNull(runBlocking { h.graph.chatEdits.entryOverride(entries().first { it.key == jane }) })
    }

    @Test
    fun `mark_ride on a person with a standing answer keeps that answer and labels the one payment`() {
        val jane = entries().single { it.counterpartyName == "JANE EXAMPLE" }.key
        runBlocking { h.repository.answerCategory(jane, CategoryId("people.family"), codes.godwill.themis.core.categories.PersonMode.ALWAYS_THIS, null) }
        apply(WriteRequest.SetCategory(listOf(jane), "transport.ride_hailing", ride = true))
        assertEquals(CategoryId("transport.ride_hailing"), category(jane))
        assertEquals(codes.godwill.themis.core.categories.PersonMode.ALWAYS_THIS, runBlocking { h.repository.personModeFor(jane).first() })
    }

    @Test
    fun `mark_transfer on one out and one in confirms the pair as the review screen does, a charge stays a fee, and Undo hands it back to the engine`() {
        // KSh 5,030 out of Absa (the bank's charge inside) and KSh 5,000 into Airtel Money from someone the engine cannot tie to the owner.
        h.provider.add("AbsaBank", accountDebit("KES5,030.00"), t0 + 5 * 86_400_000)
        h.provider.add("AirtelMoney", "TEST0000045. You have received Ksh 5,000 from JOHN EXAMPLE on 06/02/26 1:03 PM. Bal: Ksh 6,000.", t0 + 5 * 86_400_000 + 60_000)
        scan()
        val out = entries().single { it.amount == Money(5_030_00) }.key
        val into = entries().single { it.amount == Money(5_000_00) && it.counterpartyName == "JOHN EXAMPLE" }.key
        val a = apply(WriteRequest.MarkTransfer(listOf(out, into), true))
        assertEquals(ActionKind.TRANSFER, a.kind)
        val paired = entries()
        val o = paired.single { it.key == out || out in it.aliases }
        assertEquals(codes.godwill.themis.core.engine.Treatment.TRANSFER, o.treatment)
        assertEquals(codes.godwill.themis.core.engine.Treatment.TRANSFER, paired.single { it.key == into || into in it.aliases }.treatment)
        assertEquals(Money(30_00), o.fee, "the bank's charge stays a fee")
        // No single-entry marks: the decision is the pair's.
        assertNull(edits(out).markedAsTransfer)
        undo(a)
        val back = entries()
        assertEquals(codes.godwill.themis.core.engine.Treatment.INCOME, back.single { it.key == into || into in it.aliases }.treatment)
    }

    /** An Absa account debit (absa.account_debit), the kind that moves money to Airtel Money. */
    private fun accountDebit(amount: String) =
        "Dear Customer a Debit has been made for $amount on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries"

    /** KSh 5,030 out of Absa (the bank's charge inside) and, a minute later, KSh 5,000 into Airtel Money from JOHN EXAMPLE. */
    private fun chargePair(): Pair<TransactionKey, TransactionKey> {
        h.provider.add("AbsaBank", accountDebit("KES5,030.00"), t0 + 5 * 86_400_000)
        h.provider.add("AirtelMoney", "TEST0000045. You have received Ksh 5,000 from JOHN EXAMPLE on 06/02/26 1:03 PM. Bal: Ksh 6,000.", t0 + 5 * 86_400_000 + 60_000)
        scan()
        return entries().single { it.amount == Money(5_030_00) }.key to entries().single { it.amount == Money(5_000_00) && it.counterpartyName == "JOHN EXAMPLE" }.key
    }

    private fun transferAnswers() = runBlocking { h.database.edits().ownerDecisions() }

    @Test
    fun `mark_transfer never pairs a debit with a receipt that cannot be the same money`() {
        // KSh 50,000 out of Absa; three days later KSh 100 into Airtel Money from JANE EXAMPLE.
        h.provider.add("AbsaBank", accountDebit("KES50,000.00"), t0 + 5 * 86_400_000)
        h.provider.add("AirtelMoney", "TEST0000046. You have received Ksh 100 from JANE EXAMPLE on 09/02/26 1:03 PM. Bal: Ksh 6,000.", t0 + 8 * 86_400_000)
        // KSh 100 out of Absa, and a minute later KSh 5,000 in: more arrived than left.
        h.provider.add("AbsaBank", accountDebit("KES100.00"), t0 + 10 * 86_400_000)
        h.provider.add("AirtelMoney", "TEST0000047. You have received Ksh 5,000 from JOHN EXAMPLE on 11/02/26 1:03 PM. Bal: Ksh 11,000.", t0 + 10 * 86_400_000 + 60_000)
        scan()
        val big = entries().single { it.amount == Money(50_000_00) }.key
        val small = entries().single { it.amount == Money(100_00) && it.counterpartyName == "JANE EXAMPLE" }.key
        val before = h.database.dumpEdits()
        val refused = assertIs<WriteOutcome.Refused>(runBlocking { writer.apply(WriteRequest.MarkTransfer(listOf(big, small), true), "far") })
        assertTrue(refused.reason.isNotBlank())
        val out = entries().single { it.amount == Money(100_00) && it.account == Provider.ABSA }.key
        val into = entries().single { it.amount == Money(5_000_00) && it.counterpartyName == "JOHN EXAMPLE" }.key
        assertIs<WriteOutcome.Refused>(runBlocking { writer.apply(WriteRequest.MarkTransfer(listOf(out, into), true), "more-in") })
        assertEquals(before, h.database.dumpEdits(), "the pair was confirmed, or marked entry by entry")
        assertTrue(transferAnswers().confirmedTransfers.isEmpty())
    }

    @Test
    fun `Undo of a pair the chat confirmed puts back the owner's earlier answer, and leaves a later one`() {
        val (out, into) = chargePair()
        runBlocking { h.repository.confirmTransferLink(out, into, false) }
        val a = apply(WriteRequest.MarkTransfer(listOf(out, into), true))
        assertTrue((out to into) in transferAnswers().confirmedTransfers)
        undo(a)
        assertTrue((out to into) in transferAnswers().rejectedTransfers, "the owner's own Not a transfer was wiped by the Undo")

        // The owner answered again after the chat: Undo leaves that answer alone.
        runBlocking { h.repository.confirmTransferLink(out, into, true) }
        runBlocking { h.repository.withdrawTransferLink(out, into) }
        val b = apply(WriteRequest.MarkTransfer(listOf(out, into), true))
        runBlocking { h.repository.confirmTransferLink(out, into, false) }
        undo(b)
        assertTrue((out to into) in transferAnswers().rejectedTransfers)
    }

    @Test
    fun `Undo of mark_ride takes away the ask-each-time answer it gave the person`() {
        val jane = entries().single { it.counterpartyName == "JANE EXAMPLE" }.key
        val a = apply(WriteRequest.SetCategory(listOf(jane), "transport.ride_hailing", ride = true))
        assertTrue(runBlocking { h.repository.categories.currentMemory() }.people.isNotEmpty())
        undo(a)
        assertTrue(runBlocking { h.repository.categories.currentMemory() }.people.isEmpty(), "a person rule outlived the Undo")
        assertNull(runBlocking { h.graph.chatEdits.entryOverride(entries().first { it.key == jane }) })
    }

    /** The owner's edit tables, as text. */
    private fun codes.godwill.themis.data.db.ThemisDatabase.dumpEdits() =
        dump().filterKeys { it.startsWith("edit_") || it == "balance_anchor" || it.startsWith("memory") || it == "meta" }

    @Test
    fun `mark_not_transfer on a pair confirmed as one move undoes the pair, and Undo confirms it again`() {
        val (out, into) = chargePair()
        apply(WriteRequest.MarkTransfer(listOf(out, into), true))
        val not = apply(WriteRequest.MarkTransfer(listOf(out, into), false))
        val l = entries()
        assertTrue(l.none { (it.key == out || out in it.aliases || it.key == into || into in it.aliases) && it.treatment == codes.godwill.themis.core.engine.Treatment.TRANSFER }, "the pair stayed a transfer")
        assertTrue((out to into) in transferAnswers().rejectedTransfers)
        undo(not)
        assertTrue((out to into) in transferAnswers().confirmedTransfers)
    }

    @Test
    fun `money out and money in marked together as more than one pair are refused`() {
        val (out, into) = chargePair()
        val third = keysOf("EXAMPLE TRADERS").single()
        val before = h.database.dumpEdits()
        assertIs<WriteOutcome.Refused>(runBlocking { writer.apply(WriteRequest.MarkTransfer(listOf(out, into, third), true), "three") })
        assertEquals(before, h.database.dumpEdits())
    }

    @Test
    fun `mark_transfer on a pair the owner had marked side by side still keeps the bank charge, and Undo puts the marks back`() {
        val (out, into) = chargePair()
        runBlocking { h.repository.markTransfers(listOf(out), false) }
        val a = apply(WriteRequest.MarkTransfer(listOf(out, into), true))
        val debit = entries().single { it.key == out || out in it.aliases }
        assertEquals(codes.godwill.themis.core.engine.Treatment.TRANSFER, debit.treatment)
        assertEquals(Money(30_00), debit.fee, "the bank's charge inside the debit vanished")
        undo(a)
        assertEquals(false, edits(out).markedAsTransfer, "the owner's own mark did not come back")
        assertTrue((out to into) !in transferAnswers().confirmedTransfers)
    }

    @Test
    fun `a one-sided mark_transfer is refused while an entry that could be the other side is near`() {
        // KSh 50,000 out of Absa; an hour later KSh 49,800 into Airtel Money from JANE EXAMPLE: the same money less a charge.
        h.provider.add("AbsaBank", accountDebit("KES50,000.00"), t0 + 5 * 86_400_000)
        h.provider.add("AirtelMoney", "TEST0000048. You have received Ksh 49,800 from JANE EXAMPLE on 06/02/26 1:03 PM. Bal: Ksh 55,000.", t0 + 5 * 86_400_000 + 3_600_000)
        scan()
        val big = entries().single { it.amount == Money(50_000_00) }.key
        val before = h.database.dumpEdits()
        val refused = assertIs<WriteOutcome.Refused>(runBlocking { writer.apply(WriteRequest.MarkTransfer(listOf(big), true), "one") }, "KSh 50,000 left money out on a one-sided mark")
        assertTrue(refused.reason.contains("pair"))
        // The model never pairs a stranger's receipt on its own guess: the owner says yes first.
        assertTrue(refused.reason.contains("ask the owner") && refused.reason.contains("yes"), refused.reason)
        assertFalse(refused.reason.contains("Find it and mark the two together"))
        assertEquals(before, h.database.dumpEdits())
    }

    /** KSh 50,000 out of Absa and, an hour later, [receipt] into Airtel Money. Returns the debit and the receipt. */
    private fun debitWithReceiptNear(receipt: String): Pair<TransactionKey, TransactionKey> {
        h.provider.add("AbsaBank", accountDebit("KES50,000.00"), t0 + 5 * 86_400_000)
        h.provider.add("AirtelMoney", receipt, t0 + 5 * 86_400_000 + 3_600_000)
        scan()
        return entries().single { it.amount == Money(50_000_00) }.key to entries().single { it.counterpartyName == "JANE EXAMPLE" && it.account == Provider.AIRTEL_MONEY && it.amount != Money(500_00) }.key
    }

    @Test
    fun `a one-sided mark_transfer goes through when the entry near it cannot be the same money`() {
        val (big, _) = debitWithReceiptNear("TEST0000048. You have received Ksh 100 from JANE EXAMPLE on 06/02/26 1:03 PM. Bal: Ksh 6,000.")
        val a = apply(WriteRequest.MarkTransfer(listOf(big), true))
        assertEquals(ActionKind.TRANSFER, a.kind)
        assertEquals(true, edits(big).markedAsTransfer)
    }

    @Test
    fun `a one-sided mark_transfer goes through when the owner already said the entry near it is not the other side`() {
        val receipt = "TEST0000048. You have received Ksh 49,800 from JANE EXAMPLE on 06/02/26 1:03 PM. Bal: Ksh 55,000."
        val (big, near) = debitWithReceiptNear(receipt)
        runBlocking { h.repository.confirmTransferLink(big, near, false) }
        val first = apply(WriteRequest.MarkTransfer(listOf(big), true))
        assertEquals(true, edits(big).markedAsTransfer, "refused after the owner said no to that pair")
        undo(first)
        runBlocking { h.repository.withdrawTransferLink(big, near) }
        // The receipt itself is "not a transfer" on the owner's word: it is nobody's other side.
        runBlocking { h.repository.markTransfers(listOf(near), false) }
        apply(WriteRequest.MarkTransfer(listOf(big), true))
        assertEquals(true, edits(big).markedAsTransfer)
    }

    @Test
    fun `the latest answer on a pair wins even when the earlier one was given under a key from before a merge`() {
        // A card settlement read first; its hold arrives late, and the two merge under the hold's key.
        h.provider.add("AbsaBank", codes.godwill.themis.testing.Fixtures.absaCard("KES100.00", "UBER TRIP help.uber.comNL"), t0 + 3_600_000)
        scan()
        val settlement = entries().single { it.account == Provider.ABSA }.key
        h.provider.add("AbsaBank", codes.godwill.themis.testing.Fixtures.absaCard("KES100.00", "UBER * PENDING help.uber.comNL"), t0)
        scan()
        val merged = entries().single { it.account == Provider.ABSA }
        assertTrue(settlement in merged.aliases)
        val other = keysOf("JANE EXAMPLE").single()
        runBlocking {
            h.database.edits().insert(codes.godwill.themis.data.db.LinkEditRow(kind = "TRANSFER", fromKey = settlement.value, toKey = other.value, confirmed = true, madeAtMs = 1))
            h.database.edits().insert(codes.godwill.themis.data.db.LinkEditRow(kind = "TRANSFER", fromKey = merged.key.value, toKey = other.value, confirmed = false, madeAtMs = 2))
        }
        assertEquals(false, runBlocking { h.graph.chatEdits.transferAnswer(merged.key, other) })
    }

    @Test
    fun `pairing never loses the owner's marks when confirming the pair fails`() {
        val (out, into) = chargePair()
        runBlocking { h.repository.markTransfers(listOf(out, into), true) }
        val before = h.database.dumpEdits()
        val sql = h.database.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER fail_link BEFORE INSERT ON edit_link BEGIN SELECT RAISE(ABORT, 'test'); END")
        try {
            assertTrue(runCatching { runBlocking { writer.apply(WriteRequest.MarkTransfer(listOf(out, into), true), "fails") } }.isFailure)
        } finally {
            sql.execSQL("DROP TRIGGER fail_link")
        }
        assertEquals(before, h.database.dumpEdits(), "the owner's marks were cleared but the pair was never confirmed")
    }
}

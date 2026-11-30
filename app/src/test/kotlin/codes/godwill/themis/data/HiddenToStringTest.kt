package codes.godwill.themis.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.data.db.CategoryEditRow
import codes.godwill.themis.data.db.GapReasonEditRow
import codes.godwill.themis.data.db.GapRow
import codes.godwill.themis.data.db.LabelEditRow
import codes.godwill.themis.data.db.LedgerEntryAliasRow
import codes.godwill.themis.data.db.LedgerEntryMessageRow
import codes.godwill.themis.data.db.LinkEditRow
import codes.godwill.themis.data.db.MessageRow
import codes.godwill.themis.data.db.MessageTemplate
import codes.godwill.themis.data.db.MetaRow
import codes.godwill.themis.data.db.NoteEditRow
import codes.godwill.themis.data.db.OutcomeKind
import codes.godwill.themis.data.db.ReviewDismissalEditRow
import codes.godwill.themis.data.db.ReviewItemEntryRow
import codes.godwill.themis.data.db.ReviewItemMessageRow
import codes.godwill.themis.data.db.ReviewItemRow
import codes.godwill.themis.data.db.StaleDecisionKeyRow
import codes.godwill.themis.data.db.StaleDecisionRow
import codes.godwill.themis.data.db.TransferMarkEditRow
import codes.godwill.themis.data.db.TransferRow
import codes.godwill.themis.data.db.UncountedMessageRow
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.YearMonth
import kotlin.test.assertTrue

/**
 * Data-layer values that hold names, numbers, notes, labels, keys or amounts never print them:
 * a crash report or a debugger's string of an object must not carry the owner's data.
 * Sentinels are made up; the phone number is built from pieces at run time.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class HiddenToStringTest {

    private val name = "JANE EXAMPLE"
    private val phone = "07" + "000000" + "42"
    private val note = "for JANE lunch"
    private val label = "rent share"
    private val txKey = TransactionKey.ofAirtelId("TEST0000001").value
    private val otherKey = TransactionKey.ofAirtelId("TEST0000002").value
    private val messageKey = "mk-sentinel-0000"
    private val amount = 987_654_321L
    private val sentinels = listOf(name, phone, note, label, "TEST0000001", "TEST0000002", messageKey, amount.toString(), "gap-sentinel", "review-sentinel", "fingerprint-sentinel")

    private fun assertHidden(value: Any) {
        val text = value.toString()
        val leaked = sentinels.filter { it in text }
        assertTrue(leaked.isEmpty(), "${value::class.simpleName}.toString() shows ${leaked.size} sentinel value(s)")
    }

    @Test
    fun `entities and views built with sentinel values print none of them`() {
        listOf(
            MessageRow(messageKey, "airtelmoney", amount, amount, amount, 1, OutcomeKind.UNKNOWN.name, name, null, amount),
            LedgerEntryMessageRow(messageKey, txKey),
            LedgerEntryAliasRow(txKey, otherKey),
            TransferRow(0, "review-sentinel", txKey, otherKey, "OWN_IDENTITY"),
            GapRow(0, "gap-sentinel", txKey, otherKey, amount, "KES", note),
            UncountedMessageRow(messageKey, 0, "IGNORED", name),
            ReviewItemRow(0, "review-sentinel", "ONE_SIDED_TRANSFER"),
            ReviewItemEntryRow(0, 0, txKey),
            ReviewItemMessageRow(0, 0, messageKey),
            StaleDecisionRow(0, "GAP_REASON", "gap-sentinel"),
            StaleDecisionKeyRow(0, 0, txKey),
            CategoryEditRow(1, txKey, name, amount),
            NoteEditRow(1, txKey, note, amount),
            LabelEditRow(1, txKey, label, true, amount),
            TransferMarkEditRow(1, txKey, true, amount),
            LinkEditRow(1, "REFUND", txKey, otherKey, true, amount),
            GapReasonEditRow(1, "gap-sentinel", note, amount),
            ReviewDismissalEditRow(1, "review-sentinel", true, amount),
            MetaRow("key_fingerprint", "fingerprint-sentinel"),
            codes.godwill.themis.data.db.OwnCategoryRow(1, "own_aaaaaaaaaa", name, amount),
            codes.godwill.themis.ui.model.CategoryUi("own_aaaaaaaaaa", name, isOwn = true),
            codes.godwill.themis.ui.model.NewCategoryUi(name, "food"),
            codes.godwill.themis.ui.model.OwnCategoriesUi(listOf(codes.godwill.themis.ui.model.CategoryUi("own_aaaaaaaaaa", name, isOwn = true)), takenNames = setOf(name)),
            codes.godwill.themis.ui.model.CategoryChoicesUi(takenNames = setOf(name)),
            codes.godwill.themis.ui.screens.CategoryAnswer(codes.godwill.themis.ui.model.CategoryUi("own_aaaaaaaaaa", name, isOwn = true), note, null, codes.godwill.themis.ui.model.NewCategoryUi(name, null)),
            MessageTemplate(messageKey, name),
            EntryEdits(category = name, note = note, labels = setOf(label), markedAsTransfer = true),
            MessageInfo(MessageKey(messageKey), phone, amount, amount, OutcomeKind.UNKNOWN, name, 1),
            ReviewEntry.UnknownMessage(MessageInfo(MessageKey(messageKey), phone, amount, null, OutcomeKind.UNKNOWN, null, 1), name),
            ReviewEntry.Ledger(ReviewItem(ReviewReason.ONE_SIDED_TRANSFER, listOf(TransactionKey.restore(txKey))), false),
        ).forEach(::assertHidden)
    }

    @Test
    fun `values read back from the database print none of the owner's data`() {
        Harness.grantSms()
        val h = Harness()
        try {
            val at = Fixtures.at(2026, 2, 1, 13, 0)
            h.provider.add("AirtelMoney", "TEST0000001. Ksh 4,321 sent to $name $phone on 01/02/26 at 1:00 PM. Fee: Ksh 0 Bal: Ksh 5,000.", at, at)
            runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }
            val key = TransactionKey.ofAirtelId("TEST0000001")
            runBlocking {
                h.repository.setNote(key, note)
                h.repository.addLabel(key, label)
            }
            val sentinelsHere = sentinels + "4,321" + "432100"
            fun check(value: Any) {
                val text = value.toString()
                assertTrue(sentinelsHere.none { it in text }, "${value::class.simpleName}.toString() shows owner data")
            }
            runBlocking { h.database.ledger().allEntries() }.forEach(::check)
            runBlocking { h.repository.entriesForMonth(YearMonth.of(2026, 2)).first() }.forEach(::check)
            check(runBlocking { h.repository.edits().first() })
            runBlocking { h.repository.messagesBehind(key).first() }.forEach(::check)
        } finally {
            h.close()
        }
    }
}

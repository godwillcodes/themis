package codes.godwill.themis.ui.model

import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.ui.ThemisAppState
import codes.godwill.themis.ui.screens.CategoryAnswer
import codes.godwill.themis.ui.state.AppUi
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/**
 * Every UI model that holds a name, number, note, label, key or amount prints none of them, so a
 * log line or a failed assertion never carries private data. Each is built with sentinel values
 * and its toString() searched for every one. Synthetic values only.
 */
class PrivateToStringTest {

    private val name = "JANE EXAMPLE"
    private val phone = "0700000042"
    private val ending = "XX9999"
    private val note = "SENTINEL NOTE"
    private val label = "SENTINEL LABEL"
    private val txKey = "airtel:TEST0000001"
    private val msgKey = "SENTINELMSGKEY"
    private val amount = UiMoney(987_654_32)
    private val sentinels = listOf(name, phone, ending, note, label, txKey, msgKey, "98765432", "987,654", "987654")

    private val row = TransactionRowUi(
        key = txKey,
        title = name,
        kind = KindUi.SEND_TO_PERSON,
        occurredAtMs = 0,
        timeApproximate = false,
        amount = amount,
        flow = Flow.OUT,
        treatment = TreatmentUi.SPENDING,
        account = AccountUi.AIRTEL_MONEY,
        fee = amount,
        category = label,
        figures = setOf(Figure.MONEY_OUT),
        share = FigureShare(Figure.FEES, amount),
    )
    private val detail = TransactionDetailUi(
        row = row,
        counterpartyNumber = phone,
        institution = name,
        reference = ending,
        location = name,
        balanceAfter = amount,
        messageCount = 1,
        templates = listOf(label),
        transferPartner = row,
        refundOf = row,
    )
    private val day = DayGroupUi(LocalDate.of(2026, 2, 1), null, listOf(row), amount)
    private val summary = MonthSummaryUi(
        month = YearMonth.of(2026, 2),
        figures = mapOf(Figure.MONEY_OUT to amount),
        keys = mapOf(Figure.MONEY_OUT to listOf(txKey)),
        foreign = listOf(amount),
        accounts = emptyList(),
        amounts = mapOf(Figure.MONEY_OUT to mapOf(txKey to amount)),
    )
    private val overview = MonthOverviewUi(summary, listOf(day), LocalDate.of(2026, 2, 3), reviewCount = 1)
    private val reviewItem = ReviewItemUi(
        id = "BALANCE_GAP:$txKey",
        kind = ReviewKind.BALANCE_GAP,
        entries = listOf(row),
        gapDifference = amount,
        gapId = txKey,
        messageKeys = listOf(msgKey),
        messageCount = 1,
        sender = name,
    )
    private val category = CategoryUi("food.groceries", "Groceries", "Food")
    private val picker = CategoryPickerUi(row, listOf(category), listOf(CategoryGroupUi("Food", listOf(category))), isPerson = true, selectedId = label)
    private val accounts = AccountsPromptUi(absaEnding = ending, airtelNumber = phone, isEdit = true)
    private val queue = ReviewQueueUi(listOf(ReviewSectionUi(ReviewGroup.BALANCE_GAPS, listOf(reviewItem))))

    private fun assertHidden(what: String, value: Any) {
        val text = value.toString()
        sentinels.forEach { assertFalse("$what prints a private value", it in text) }
    }

    @Test fun `ui models print no names, numbers, notes, labels, keys or amounts`() {
        assertHidden("TransactionRowUi", row)
        assertHidden("TransactionDetailUi", detail)
        assertHidden("DayGroupUi", day)
        assertHidden("MonthSummaryUi", summary)
        assertHidden("MonthOverviewUi", overview)
        assertHidden("ReviewItemUi", reviewItem)
        assertHidden("ReviewSectionUi", queue.sections.single())
        assertHidden("ReviewQueueUi", queue)
        assertHidden("CategoryPickerUi", picker)
        assertHidden("AccountsPromptUi", accounts)
        assertHidden("FigureShare", FigureShare(Figure.FEES, amount))
        assertHidden("CategoryAnswer", CategoryAnswer(category, note, PersonRule.ALWAYS))
        assertHidden("UnknownMessageRef", UnknownMessageRef(MessageKey(msgKey), 0, name))
        assertHidden("LoadState.Ready", LoadState.Ready(overview))
        assertHidden("MessagePreviewUi.Found", MessagePreviewUi.Found(listOf(name, phone)))
    }

    @Test fun `the app state and what it is built from print nothing private`() {
        val state = ThemisAppState(
            accounts = accounts,
            overview = LoadState.Ready(overview),
            review = queue,
            details = mapOf(txKey to detail),
            picker = picker,
            today = LocalDate.of(2026, 2, 3),
            aliases = mapOf(txKey to txKey),
        )
        assertHidden("ThemisAppState", state)
        assertHidden("AppUi", AppUi(YearMonth.of(2026, 2), PermissionState.GRANTED, pickerKey = txKey))
        // AppData is checked in AppStateTest, built from a real repository.
    }
}

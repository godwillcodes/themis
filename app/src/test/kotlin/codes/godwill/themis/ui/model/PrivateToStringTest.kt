package codes.godwill.themis.ui.model

import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.ui.ThemisAppState
import codes.godwill.themis.ui.screens.CategoryAnswer
import codes.godwill.themis.ui.state.AppUi
import org.junit.Assert.assertEquals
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

    @Test fun `phase 6 and 7 models print no names, notes, keys or amounts`() {
        val money = ValueUi.Money(amount, figureId = txKey)
        val group = FirstRunGroupUi(id = txKey, name = name, isPerson = true, total = amount, count = 3, suggestions = listOf(category))
        val firstRun = FirstRunUi(listOf(group), coveredBp = 7_200, moreToTarget = 31, reachableBp = 9_500, spending = amount)
        val observation = ObservationUi(
            txKey, InsightSection.PEOPLE, "{subject} is the person you pay most: {amount} across {count}.",
            mapOf("subject" to ValueUi.Subject(name, SubjectKind.PERSON), "amount" to money, "count" to ValueUi.Count(98765432, CountNounUi.PAYMENTS)),
            ConfidenceUi.LOW, isComparison = false, daysOfHistory = 49,
        )
        val bar = BarUi(name, amount, 4_200, txKey, note = amount, count = 3, typical = amount)
        val line = EntryLineUi(row, amount, 4_200)
        val entryGroup = EntryGroupUi(EntryGroupLabel.CURRENT, amount, listOf(line))
        val figure = EntryFigureUi(txKey, FigureTitle.Bar(BarListKind.PEOPLE, name), amount, derived = false, groups = listOf(entryGroup))
        val section = InsightSectionUi(InsightSection.PEOPLE, listOf(observation), lists = listOf(BarListUi(BarListKind.PEOPLE, listOf(bar))))
        val insights = InsightsUi(YearMonth.of(2026, 2), 49, listOf(observation), listOf(section), mapOf(txKey to figure))
        val values = listOf(
            money, ValueUi.Subject(name, SubjectKind.PERSON), ValueUi.Count(98765432, null), ValueUi.Share(98765432), ValueUi.Days(98765432),
            ValueUi.Currency(label), ValueUi.Date(LocalDate.of(2026, 2, 1)), ValueUi.Messages(98765432),
        )
        values.forEach { assertHidden("ValueUi", it) }
        assertHidden("FirstRunGroupUi", group)
        assertHidden("FirstRunUi", firstRun)
        assertHidden("ObservationUi", observation)
        assertHidden("BarUi", bar)
        assertHidden("EntryLineUi", line)
        assertHidden("EntryGroupUi", entryGroup)
        assertHidden("EntryFigureUi", figure)
        assertHidden("FigureTitle.Bar", figure.title)
        assertHidden("InsightSectionUi", section)
        assertHidden("InsightsUi", insights)
        assertHidden("UnlabelledUi", UnlabelledUi(listOf(row)))
        assertHidden("PickerSubject.Group", PickerSubject.Group(group))
        assertHidden("PickerSubject.Transaction", PickerSubject.Transaction(row))
        assertHidden("CategoryPickerUi for a group", CategoryPickerUi(PickerSubject.Group(group), listOf(category)))
        assertHidden("LoadState.Ready insights", LoadState.Ready(insights))
        val rendered = codes.godwill.themis.ui.format.RenderedInsight(
            listOf(codes.godwill.themis.ui.format.Segment.Text(name), codes.godwill.themis.ui.format.Segment.Value("amount", "987,654", "987654", txKey)),
        )
        assertHidden("RenderedInsight", rendered)
        rendered.segments.forEach { assertHidden("Segment", it) }
        assertHidden("MeaningData", codes.godwill.themis.ui.state.MeaningData())
    }

    @Test fun `insights chart models print no labels, names or amounts`() {
        val item = ChartItemUi(name, amount, txKey, 98765432)
        val bar = RankedBarUi(item, 9_876, id = label)
        val ranked = RankedChartUi(listOf(bar), amount)
        val flow = MonthFlowUi(YearMonth.of(2026, 2), item, item, item, partial = false, current = true, outAll = item)
        val headline = InsightHeadlineUi(HeadlineTone.MORE, 98765432, amount, amount, 98765432, name)
        val pace = PaceChartUi(YearMonth.of(2026, 2), 28, listOf(item), YearMonth.of(2026, 1), listOf(98765432L), amount)
        val calendar = CalendarUi(YearMonth.of(2026, 2), 1, listOf(item), listOf(4), amount)
        val trend = TrendUi(name, label, listOf(item), amount)
        val mover = MoverUi(name, label, amount, amount, txKey)
        val row = codes.godwill.themis.ui.components.charts.TableRowUi(name, listOf("98765432"), name, txKey, 98765432)
        val table = codes.godwill.themis.ui.components.charts.ChartTableUi(listOf(label), listOf(row))
        val charts = InsightChartsUi(YearMonth.of(2026, 2), headline, item, item, pace, ranked, listOf(mover), listOf(item), calendar, listOf(item), ranked, listOf(flow), listOf(trend))
        assertHidden("ChartItemUi", item)
        assertHidden("RankedBarUi", bar)
        assertHidden("RankedChartUi", ranked)
        assertHidden("MonthFlowUi", flow)
        assertHidden("InsightHeadlineUi", headline)
        assertHidden("PaceChartUi", pace)
        assertHidden("CalendarUi", calendar)
        assertHidden("TrendUi", trend)
        assertHidden("MoverUi", mover)
        assertHidden("TableRowUi", row)
        assertHidden("ChartTableUi", table)
        assertHidden("InsightChartsUi", charts)
        assertHidden("ChartScale", codes.godwill.themis.ui.components.charts.ChartScale(98765432L, 98765432L, 98765432L))
    }

    @Test fun `phase 10 models print nothing they hold`() {
        val stamp = codes.godwill.themis.data.db.MessageStamp(name, "EVENT", 98765432L, "EVIDENCE_SENT")
        val sender = SenderReadingUi(
            name, read = 98765432, transactions = 98765432, evidence = 98765432, ignored = 98765432, sensitive = 98765432,
            unknown = 98765432, unknownRecent = 98765432, unknownWaiting = 98765432, newest = LocalDate.of(2026, 2, 1),
            newestTransaction = LocalDate.of(2026, 2, 1), quietDays = 98765432, transactionQuietDays = 98765432, ignoredRising = true,
        )
        val reading = MessageReadingUi(listOf(sender))
        val lockSettings = LockSettingsUi(enabled = true, delay = codes.godwill.themis.lock.LockDelay.FIVE_MINUTES, phoneHasScreenLock = false)
        val lockScreen = codes.godwill.themis.lock.LockScreenState(codes.godwill.themis.lock.LockState.Locked(), explainNoScreenLock = true, offerFallback = true)
        val hidden = mapOf(
            "MessageStamp" to stamp, "SenderReadingUi" to sender, "MessageReadingUi" to reading,
            "LockSettingsUi" to lockSettings, "LockScreenState" to lockScreen,
        )
        hidden.forEach { (what, value) ->
            assertHidden(what, value)
            assertEquals("$what(hidden)", value.toString())
        }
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
            unlabelled = UnlabelledUi(listOf(row)),
        )
        assertHidden("ThemisAppState", state)
        assertHidden("AppUi", AppUi(YearMonth.of(2026, 2), PermissionState.GRANTED, pickerKey = txKey))
        // AppData is checked in AppStateTest, built from a real repository.
    }
}

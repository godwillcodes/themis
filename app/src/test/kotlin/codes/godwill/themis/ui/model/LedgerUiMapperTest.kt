package codes.godwill.themis.ui.model

import codes.godwill.themis.R
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.totals
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.SampleData.key
import codes.godwill.themis.ui.preview.SampleData.ms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

class LedgerUiMapperTest {

    // --- Nothing unmapped -------------------------------------------------------------------

    @Test fun `every Treatment maps to a distinct label and a semantic colour`() {
        val mapped = Treatment.entries.map { LedgerUiMapper.treatment(it) }
        assertEquals("Two treatments map to one UI treatment", Treatment.entries.size, mapped.toSet().size)
        assertEquals(TreatmentUi.entries.toSet(), mapped.toSet())
        mapped.forEach { assertNotEquals(0, it.label) }
        assertEquals(mapped.size, mapped.map { it.label }.toSet().size)
        Treatment.entries.forEach { assertEquals(it.name, LedgerUiMapper.treatment(it).name) }
    }

    @Test fun `every ReviewReason maps to a label, a section and two actions`() {
        val mapped = ReviewReason.entries.map { LedgerUiMapper.reviewKind(it) }
        assertEquals(ReviewReason.entries.size, mapped.toSet().size)
        ReviewReason.entries.forEach { assertEquals(it.name, LedgerUiMapper.reviewKind(it).name) }
        ReviewKind.entries.forEach {
            assertNotEquals(0, it.label)
            assertNotEquals(it.primary, it.secondary)
        }
        assertEquals(ReviewKind.entries.size, ReviewKind.entries.map { it.label }.toSet().size)
        // Every section the review screen promises has something that lands in it.
        assertEquals(ReviewGroup.entries.toSet(), ReviewKind.entries.map { it.group }.toSet())
    }

    @Test fun `every provider and every event kind maps`() {
        Provider.entries.forEach { assertEquals(it.name, LedgerUiMapper.account(it).name) }
        EventKind.entries.forEach { assertEquals(it.name, LedgerUiMapper.kind(it).name) }
        assertEquals(Verification.BALANCE_CHECKED, LedgerUiMapper.account(Provider.AIRTEL_MONEY).verification)
        assertEquals(Verification.FROM_ALERTS, LedgerUiMapper.account(Provider.ABSA).verification)
    }

    @Test fun `every label resource exists in strings xml with text`() {
        val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        // Strings live in several files (strings.xml, strings_design.xml, strings_money.xml, ...).
        val xml = File("src/main/res/values").listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }!!
            .sortedBy { it.name }.joinToString("\n") { it.readText() }
        val ids = buildList {
            TreatmentUi.entries.forEach { add(it.label) }
            ReviewKind.entries.forEach { add(it.label) }
            ReviewGroup.entries.forEach { add(it.title); add(it.explanation) }
            ReviewAction.entries.forEach { add(it.label) }
            Figure.entries.forEach { add(it.label) }
            AccountUi.entries.forEach { add(it.label) }
            Verification.entries.forEach { add(it.label); add(it.explanation) }
            KindUi.entries.forEach { add(it.label) }
            FailureReason.entries.forEach { add(it.title); add(it.body) }
        }
        ids.forEach { id ->
            val name = names[id] ?: error("Resource id $id is not a string")
            val match = Regex("""<string name="$name">([^<]+)</string>""").find(xml)
            assertTrue("no strings file has text for $name", match != null && match.groupValues[1].isNotBlank())
        }
    }

    @Test fun `every flow is defined and transfers follow the message direction`() {
        for (t in Treatment.entries) for (k in EventKind.entries) LedgerUiMapper.flow(t, k)
        assertEquals(Flow.IN, LedgerUiMapper.flow(Treatment.TRANSFER, EventKind.RECEIPT))
        assertEquals(Flow.OUT, LedgerUiMapper.flow(Treatment.TRANSFER, EventKind.ACCOUNT_DEBIT))
        assertEquals(Flow.OUT, LedgerUiMapper.flow(Treatment.SPENDING, EventKind.CARD_DEBIT))
        assertEquals(Flow.IN, LedgerUiMapper.flow(Treatment.UNCATEGORISED_REFUND, EventKind.REVERSAL))
    }

    // --- Month totals: every figure is the engine's -------------------------------------------

    private val overview = SampleData.overview
    private val summary = overview.summary
    private val engine = totals(SampleData.ledger, SampleData.month)
    private val kes = engine.byCurrency.getValue("KES")

    @Test fun `every shilling figure on screen is the engine's figure, with the engine's keys`() {
        for (f in Figure.entries) {
            if (f == Figure.FOREIGN) continue
            val e = LedgerUiMapper.engineFigure(f, kes)!!
            assertEquals("$f total", e.total.minorUnits, summary.total(f).minor)
            assertEquals("$f keys", e.lines.map { it.key.value }.distinct(), summary.keys[f].orEmpty())
            assertEquals("$f is shown only when the engine lists something", e.lines.isNotEmpty(), f in summary.figures)
        }
        // Every engine figure has exactly one place on screen.
        val shown = Figure.entries.mapNotNull { LedgerUiMapper.engineFigure(it, kes) }
        assertEquals(kes.figures().size, shown.size)
        kes.figures().forEach { (name, figure) -> assertEquals(name, 1, shown.count { it === figure }) }
    }

    @Test fun `other currencies are the engine's money out in each, kept out of shillings`() {
        val usd = engine.byCurrency.getValue("USD").moneyOut
        assertEquals(listOf(UiMoney(usd.total.minorUnits, "USD")), summary.foreign)
        assertEquals(usd.lines.map { it.key.value }, summary.keys[Figure.FOREIGN])
        assertFalse(kes.moneyOut.lines.any { it.key == key(11) })
    }

    @Test fun `the sample month's engine totals are the expected ones`() {
        // A cross-check of the sample data against a hand count, so the previews show sensible numbers.
        // 3,450 + 1,250 + 640 (pending) + 1,500 + 100 + 2,000. The USD charge is not included.
        assertEquals(UiMoney.ksh(8_940), summary.total(Figure.MONEY_OUT))
        assertEquals(UiMoney.ksh(640), summary.total(Figure.PENDING))
        assertEquals(UiMoney.ksh(85_000), summary.total(Figure.MONEY_IN))
        assertEquals(UiMoney.ksh(25), summary.total(Figure.FEES))
        assertEquals(UiMoney.ksh(5_000), summary.total(Figure.TRANSFERS_OUT))
        assertEquals(UiMoney.ksh(8_000), summary.total(Figure.TRANSFERS_IN))
        assertEquals(UiMoney.ksh(2_000), summary.total(Figure.PROBABLE_TRANSFERS_IN))
        assertEquals(UiMoney.ksh(500), summary.total(Figure.REFUNDS))
        assertEquals(UiMoney.ksh(-300), summary.total(Figure.UNEXPLAINED))
        assertEquals(UiMoney.ZERO, summary.total(Figure.LOANS_REPAID))
    }

    @Test fun `every figure's list is exactly the engine's list and adds up to the figure`() {
        val rows = overview.days.flatMap { it.rows }.associateBy { it.key }
        for (f in Figure.entries) {
            val listed = overview.filtered(f).flatMap { it.rows }
            assertEquals("$f list", summary.keys[f].orEmpty().toSet(), listed.map { it.key }.toSet())
            assertEquals(summary.count(f), listed.size)
            if (f == Figure.FOREIGN) continue
            val lines = LedgerUiMapper.engineFigure(f, kes)!!.lines
            assertEquals("$f lines add up", summary.total(f).minor, lines.sumOf { it.amount.minorUnits })
            lines.forEach { assertTrue("$f row knows it is in the figure", f in rows.getValue(it.key.value).figures) }
        }
        assertEquals(overview.days, overview.filtered(null))
    }

    @Test fun `the amounts a filtered list shows add up to the figure, for every figure`() {
        for (f in Figure.entries) {
            val rows = overview.filtered(f).flatMap { it.rows }
            if (f == Figure.FOREIGN) {
                // Kept per currency: each currency's rows add up to that currency's figure.
                val byCurrency = rows.groupBy { it.amount.currency }.mapValues { (_, r) -> r.map { it.amount }.reduce(UiMoney::plus) }
                assertEquals("$f", summary.foreign.associateBy { it.currency }, byCurrency)
                continue
            }
            val shown = rows.fold(UiMoney.ZERO) { a, r -> a + r.amount }
            assertEquals("$f: the amounts on screen add up to the figure", summary.total(f), shown)
        }
    }

    @Test fun `under fees each row shows its fee, and under unexplained the gap, with the whole amount beside it`() {
        val fees = overview.filtered(Figure.FEES).flatMap { it.rows }.associateBy { it.key }
        val send = fees.getValue(key(2).value)
        assertEquals(UiMoney.ksh(15), send.amount)
        assertEquals(FigureShare(Figure.FEES, UiMoney.ksh(1_250)), send.share)

        val gap = overview.filtered(Figure.UNEXPLAINED).flatMap { it.rows }.single()
        assertEquals(key(2).value, gap.key)
        assertEquals(UiMoney.ksh(-300), gap.amount)
        assertEquals(FigureShare(Figure.UNEXPLAINED, UiMoney.ksh(1_250)), gap.share)

        // A figure that counts whole amounts shows them as they are.
        overview.filtered(Figure.MONEY_OUT).flatMap { it.rows }.forEach { assertNull(it.share) }
        // No day header claims the day's spending in a filtered list.
        Figure.entries.forEach { f -> overview.filtered(f).forEach { assertNull("$f", it.spent) } }
        assertNull(overview.days.flatMap { it.rows }.firstNotNullOfOrNull { it.share })
    }

    @Test fun `each day's spending is the engine's money out on that day`() {
        val byKey = SampleData.ledger.entries.associateBy { it.key }
        for (day in overview.days) {
            val expected = kes.moneyOut.lines.filter { TimeFormat.date(byKey.getValue(it.key).occurredAtMs) == day.date }.sumOf { it.amount.minorUnits }
            assertEquals(expected, day.spent?.minor)
        }
    }

    @Test fun `nothing counted as in or out is also a transfer or a refund`() {
        val rows = overview.days.flatMap { it.rows }
        rows.forEach { r ->
            val apart = setOf(
                Figure.TRANSFERS_OUT, Figure.TRANSFERS_IN, Figure.PROBABLE_TRANSFERS_OUT, Figure.PROBABLE_TRANSFERS_IN,
                Figure.LOANS_REPAID, Figure.LOANS_RECEIVED, Figure.REFUNDS, Figure.UNLINKED_REFUNDS, Figure.FOREIGN,
            )
            assertFalse(r.figures.any { it in apart } && r.countedInOrOut)
        }
    }

    @Test fun `days are Nairobi days, newest first, with today and yesterday marked`() {
        val dates = overview.days.map { it.date }
        assertEquals(dates.sortedDescending(), dates)
        assertEquals(LocalDate.of(2026, 11, 29), overview.today)
        assertEquals(RelativeDay.TODAY, overview.days.first().relative)
        assertEquals(RelativeDay.YESTERDAY, overview.days.first { it.date == LocalDate.of(2026, 11, 28) }.relative)
        overview.days.forEach { d -> assertEquals(d.rows.sortedByDescending { it.occurredAtMs }, d.rows) }
        assertEquals(UiMoney.ksh(4_700), overview.days.first().spent)
    }

    @Test fun `a payment just after midnight in Nairobi is on the Nairobi day, not the UTC one`() {
        // 00:30 on 1 December in Nairobi is 21:30 on 30 November in UTC.
        val e = SampleData.entry(90, Provider.ABSA, EventKind.CARD_DEBIT, Treatment.SPENDING, 100, ms(2026, 12, 1, 0, 30), name = "EXAMPLE SHOP")
        val ledger = Ledger(listOf(e), emptyList(), emptyList(), emptyList(), emptyList())
        val dec = LedgerUiMapper.overview(ledger, YearMonth.of(2026, 12), ms(2026, 12, 1, 9, 0))
        assertEquals(LocalDate.of(2026, 12, 1), dec.days.single().date)
        val nov = LedgerUiMapper.overview(ledger, YearMonth.of(2026, 11), ms(2026, 12, 1, 9, 0))
        assertTrue(nov.isEmpty)
    }

    @Test fun `rows carry names, fallbacks, labels and marks`() {
        val rows = overview.days.flatMap { it.rows }.associateBy { it.key }
        val airtime = rows.getValue(key(10).value)
        assertNull(airtime.title)
        assertEquals(KindUi.AIRTIME_TOP_UP, airtime.kind)
        assertTrue(airtime.timeApproximate)
        assertTrue(rows.getValue(key(3).value).pending)
        assertTrue(rows.getValue(key(7).value).needsReview)
        assertEquals("Groceries", rows.getValue(key(1).value).category)
        assertEquals(UiMoney.ksh(15), rows.getValue(key(2).value).fee)
        // An unsettled hold is in no engine figure, but is still shown.
        assertEquals(emptySet<Figure>(), rows.getValue(key(13).value).figures)
        assertFalse(rows.getValue(key(13).value).countedInOrOut)
    }

    @Test fun `review count and month navigation`() {
        assertEquals(SampleData.ledger.review.size + SampleData.unknown.size, overview.reviewCount)
        assertFalse(overview.canGoForward)
        val earlier = LedgerUiMapper.overview(SampleData.ledger, YearMonth.of(2026, 10), SampleData.nowMs)
        assertTrue(earlier.canGoForward)
        assertTrue(earlier.isEmpty)
    }

    // --- Review queue -------------------------------------------------------------------------

    @Test fun `review queue groups items in a fixed order with unknown messages first`() {
        val q = SampleData.review
        assertEquals(SampleData.ledger.review.size + SampleData.unknown.size, q.count)
        val order = q.sections.map { it.group }
        assertEquals(order.sortedBy { it.ordinal }, order)
        assertEquals(ReviewGroup.UNKNOWN_MESSAGES, order.first())
        val unknown = q.sections.first().items
        assertEquals(listOf("Absa", "Airtel Money"), unknown.map { it.sender })
        assertTrue(unknown.all { it.entries.isEmpty() && it.messageCount == 1 })
        val gap = q.sections.single { it.group == ReviewGroup.BALANCE_GAPS }.items.single()
        assertEquals(UiMoney.ksh(-300), gap.gapDifference)
        assertEquals(2, gap.entries.size)
        assertEquals(SampleData.ledger.gaps.single().id.value, gap.gapId)
        val ids = q.sections.flatMap { it.items }.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        // Engine items carry the engine's stable id.
        assertTrue(SampleData.ledger.review.all { it.id.value in ids })
    }

    @Test fun `review rows keep the figures their transactions are part of`() {
        val monthRows = overview.days.flatMap { it.rows }.associateBy { it.key }
        val entries = SampleData.review.sections.flatMap { it.items }.flatMap { it.entries }
        assertTrue(entries.isNotEmpty())
        entries.forEach { row ->
            assertTrue(row.needsReview)
            assertEquals(row.key, monthRows.getValue(row.key).figures, row.figures)
        }
        // The probable transfer is in its figure, and the balance gap's later entry is unexplained.
        assertEquals(setOf(Figure.PROBABLE_TRANSFERS_IN), entries.first { it.key == key(7).value }.figures)
        assertTrue(Figure.UNEXPLAINED in entries.first { it.key == key(2).value }.figures)
    }

    @Test fun `items the owner put aside are left out of the queue`() {
        val hidden = SampleData.ledger.review.first().id.value
        val q = LedgerUiMapper.review(SampleData.ledger, SampleData.unknown, setOf(hidden))
        assertEquals(SampleData.review.count - 1, q.count)
        assertTrue(q.sections.flatMap { it.items }.none { it.id == hidden })
    }

    // --- Detail -------------------------------------------------------------------------------

    @Test fun `detail shows message count and template names, and links both sides`() {
        val transfer = SampleData.details.getValue(key(4).value)
        assertEquals(key(5).value, transfer.transferPartner?.key)
        val partner = SampleData.details.getValue(key(5).value)
        assertEquals(key(4).value, partner.transferPartner?.key)

        val hold = SampleData.details.getValue(key(3).value)
        assertEquals(2, hold.messageCount)
        assertEquals(listOf("absa.card_debit", "absa.card_debit.settled"), hold.templates)

        val refund = SampleData.details.getValue(key(8).value)
        assertEquals(key(9).value, refund.refundOf?.key)
        assertEquals(listOf(ReviewKind.UNCONFIRMED_REFUND_LINK), refund.reviews)

        assertNull(LedgerUiMapper.detail(SampleData.ledger, key(99), { null }))
    }

    @Test fun `amounts never print in logs`() {
        assertFalse(UiMoney.ksh(1_250).toString().contains("125"))
    }

    @Test fun `where the money came from adds up to money in, names the payer, and leaves transfers out`() {
        val o = SampleData.overview
        val sources = o.incomeSources!!
        assertEquals(o.summary.total(Figure.MONEY_IN), sources.total)
        assertEquals(sources.total.minor, sources.lines.sumOf { it.total.minor })
        assertEquals(listOf("EXAMPLE EMPLOYER LTD"), sources.lines.map { it.payer })
        // The receipts from ABSA BANK are own-account transfers, and JOHN EXAMPLE's is a probable one.
        val keys = sources.lines.flatMap { it.keys }.toSet()
        assertEquals(setOf(key(6).value), keys)
    }

    @Test fun `a month with no income has no money-came-from card`() {
        val empty = Ledger(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertNull(LedgerUiMapper.overview(empty, SampleData.month, SampleData.nowMs, emptyMap(), 0).incomeSources)
    }

    @Test fun `the detail names the payer on income only, and never on a transfer`() {
        val income = SampleData.details.getValue(key(6).value)
        assertTrue(income.paidIn)
        assertEquals("EXAMPLE EMPLOYER LTD", income.payer)
        val transfer = SampleData.details.getValue(key(5).value)
        assertFalse(transfer.paidIn)
        val spend = SampleData.details.getValue(key(2).value)
        assertFalse(spend.paidIn)
    }
}

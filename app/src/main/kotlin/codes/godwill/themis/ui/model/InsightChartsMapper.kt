package codes.godwill.themis.ui.model

import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.Series
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * Builds [InsightChartsUi] from the core's [Series] and the other insights. Pure. Each chart is
 * built from one set of the core's figures and states the total of exactly those figures, and
 * every bar or cell is registered through [register] so it opens the entries that make it up.
 *
 * [register] is InsightUiMapper's: it files a figure under a stable ID and returns the ID.
 */
internal class InsightChartsMapper(
    private val all: AllInsights,
    private val series: Series,
    private val subjectName: (InsightValue.Subject) -> String?,
    private val register: (title: FigureTitle, prefix: String, total: UiMoney, derived: Boolean, groups: List<Pair<EntryGroupLabel?, Figure>>) -> String,
) {
    private val currency = all.currency

    fun build(): InsightChartsUi {
        val month = series.month
        val monthFigure = merge(series.days)
        val spent = item(label(month), monthFigure, "spent")
        val fees = item(feesLabel(month), series.fees, "fees")
        val categories = categories()
        val headline = headline(spent.amount, categories)
        return InsightChartsUi(
            month = month,
            headline = headline,
            spent = spent,
            fees = fees,
            pace = pace(spent.amount),
            categories = categories,
            movers = movers(),
            weekdays = weekdays(),
            calendar = calendar(),
            hours = hours(),
            payees = payees(),
            incomes = incomes(),
            flows = flows(),
            trends = trends(),
        )
    }

    // ---------------------------------------------------------------- Figures

    private fun merge(figures: List<Figure>): Figure = Figure.of(currency, figures.flatMap { it.lines })

    private fun count(f: Figure): Int = f.lines.map { it.key }.distinct().size

    private fun item(label: String, f: Figure, prefix: String): ChartItemUi {
        val total = LedgerUiMapper.money(f.total)
        val id = if (f.lines.isEmpty()) null else register(FigureTitle.Bar(null, label), "c:$prefix:$label", total, false, listOf(null to f))
        return ChartItemUi(label, total, id, count(f))
    }

    private fun label(m: YearMonth): String = m.month.getDisplayName(TextStyle.FULL, Locale.UK) + " " + m.year
    private fun shortMonth(m: YearMonth): String = m.month.getDisplayName(TextStyle.SHORT, Locale.UK)
    private fun feesLabel(m: YearMonth): String = "Fees, " + label(m)

    private fun categoryName(id: String?): String? = id?.let {
        Categories.groupName(it) ?: subjectName(InsightValue.Subject(Dimension.TOP_CATEGORY, it)) ?: Categories.display(it)
    }

    // ---------------------------------------------------------------- Headline

    private fun headline(spent: UiMoney, categories: RankedChartUi?): InsightHeadlineUi {
        val previous = series.previousSameDays?.total?.minorUnits
        val (tone, pct) = InsightHeadlineUi.compare(spent.minor, previous)
        val leader = categories?.bars?.firstOrNull { it.rest == 0 && !it.unnamed && it.item.amount.minor > 0 }?.item?.label
        return InsightHeadlineUi(tone, pct, spent, previous?.let { UiMoney(it, currency) }, daysOfHistory = all.daysOfHistory, leader = leader)
    }

    // ---------------------------------------------------------------- How much, how fast

    private fun pace(spent: UiMoney): PaceChartUi {
        val month = series.month
        val days = series.days.mapIndexed { i, f ->
            val date = month.atDay(i + 1)
            item(dayLabel(date), f, "day")
        }
        val previous = series.previousDays?.let { pd ->
            pd.runningFold(0L) { a, f -> Math.addExact(a, f.total.minorUnits) }.drop(1)
        }
        return PaceChartUi(month, month.lengthOfMonth(), days, month.minusMonths(1), previous, spent)
    }

    private fun dayLabel(d: java.time.LocalDate): String =
        d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK) + " " + d.dayOfMonth + " " + shortMonth(YearMonth.from(d))

    // ---------------------------------------------------------------- Where it went

    /**
     * Net spending this month by top category ([codes.godwill.themis.core.insights.Purposes], which
     * divides exactly the lines the month's total is made of), the [TOP] biggest named ones, then
     * spending with no category, then everything else in one bar, so the bars add up to the total.
     */
    private fun categories(): RankedChartUi? {
        val groups = all.purposes.byPurpose[Dimension.TOP_CATEGORY].orEmpty()
        val total = all.purposes.total
        if (total.lines.isEmpty()) return null
        val named = groups.filter { it.purpose != null && it.spent.total.minorUnits > 0 }
        val shown = named.take(TOP)
        val unnamed = groups.firstOrNull { it.purpose == null }?.spent?.takeIf { it.lines.isNotEmpty() }
        val rest = groups.filter { it.purpose != null && it !in shown }
        val bars = ArrayList<RankedBarUi>()
        shown.forEach { p ->
            val name = categoryName(p.purpose) ?: "?"
            bars += RankedBarUi(item(name, p.spent, "cat:${p.purpose}"), p.shareBp, id = p.purpose)
        }
        if (unnamed != null) bars += RankedBarUi(item(UNNAMED_CATEGORY, unnamed, "cat:none"), bp(unnamed, total), unnamed = true)
        if (rest.isNotEmpty()) {
            val f = merge(rest.map { it.spent })
            bars += RankedBarUi(item(EVERYTHING_ELSE, f, "cat:rest"), bp(f, total), rest = rest.size)
        }
        return RankedChartUi(bars, LedgerUiMapper.money(total.total))
    }

    /**
     * Who the money went to this month, merchants and people together, from where-it-goes (which
     * leaves the fee charges to the fees figure): the [TOP] biggest, the unnamed, then everyone else.
     */
    private fun payees(): RankedChartUi? {
        val w = all.whereItGoes
        val total = w.total
        if (total.lines.isEmpty()) return null
        val groups = (w.groups[Dimension.MERCHANT].orEmpty() + w.groups[Dimension.PERSON].orEmpty()).filter { it.current.lines.isNotEmpty() }
        val named = groups.filter { it.group != null && it.current.total.minorUnits > 0 }
            .sortedWith(compareByDescending<codes.godwill.themis.core.insights.GroupSpending> { it.current.total.minorUnits }.thenBy { it.group })
        val shown = named.take(TOP)
        val unnamed = groups.filter { it.group == null }.map { it.current }.takeIf { it.isNotEmpty() }?.let(::merge)
        val rest = groups.filter { it.group != null && it !in shown }
        val bars = ArrayList<RankedBarUi>()
        shown.forEach { g ->
            val dimension = g.dimension
            val name = subjectName(InsightValue.Subject(dimension, g.group!!)) ?: UNNAMED_PAYEE
            bars += RankedBarUi(item(name, g.current, "who:${g.group}"), g.shareBp)
        }
        if (unnamed != null && unnamed.lines.isNotEmpty()) bars += RankedBarUi(item(UNNAMED_PAYEE, unnamed, "who:none"), bp(unnamed, total), unnamed = true)
        if (rest.isNotEmpty()) {
            val f = merge(rest.map { it.current })
            bars += RankedBarUi(item(EVERYONE_ELSE, f, "who:rest"), bp(f, total), rest = rest.size)
        }
        return RankedChartUi(bars, LedgerUiMapper.money(total.total))
    }

    /**
     * Where this month's money came from, by who paid it (core IncomeSources, from exactly the lines of
     * the month's money-in figure, so moves between the owner's own accounts are never in it): the
     * [TOP] biggest payers, then the income whose messages name nobody as its own bar, then everyone
     * else in one bar. The bars add up to the month's money in.
     */
    private fun incomes(): RankedChartUi? {
        val view = all.incomeSources ?: return null
        val moneyIn = series.months.firstOrNull { it.month == series.month }?.moneyIn ?: return null
        if (view.isEmpty || moneyIn.lines.isEmpty()) return null
        val linesOf = moneyIn.lines.groupBy { it.key }
        fun figureOf(src: codes.godwill.themis.core.income.IncomeSource): Figure = Figure.of(currency, src.entries.flatMap { linesOf[it].orEmpty() }.distinct())
        val shown = view.sources.take(TOP)
        val rest = view.sources.drop(TOP)
        val bars = ArrayList<RankedBarUi>()
        shown.forEachIndexed { i, src ->
            val name = codes.godwill.themis.ui.format.displayName(src.payer!!)
            bars += RankedBarUi(item(name, figureOf(src), "from:$i"), bp(figureOf(src), moneyIn))
        }
        view.unnamed?.let { u -> bars += RankedBarUi(item(UNNAMED_PAYER, figureOf(u), "from:none"), bp(figureOf(u), moneyIn), unnamed = true) }
        if (rest.isNotEmpty()) {
            val f = merge(rest.map(::figureOf))
            bars += RankedBarUi(item(EVERYONE_ELSE_PAID, f, "from:rest"), bp(f, moneyIn), rest = rest.size)
        }
        return RankedChartUi(bars, LedgerUiMapper.money(moneyIn.total))
    }

    private fun bp(part: Figure, whole: Figure): Int = InsightUiMapper.shareBp(part.total.minorUnits, whole.total.minorUnits)

    /** The categories that moved most against the same days of last month, each opening both sides. */
    private fun movers(): List<MoverUi> {
        val c = all.changes
        if (!c.previousCovered) return emptyList()
        return c.vsPrevious[Dimension.TOP_CATEGORY].orEmpty().take(TOP_MOVERS).map { m ->
            val name = categoryName(m.group) ?: UNNAMED_CATEGORY
            val change = LedgerUiMapper.money(m.change)
            val id = register(
                FigureTitle.Bar(null, name), "c:move:${m.group}", change, true,
                listOf(EntryGroupLabel.CURRENT to m.current, EntryGroupLabel.PREVIOUS to m.previous),
            )
            MoverUi(name, m.group, LedgerUiMapper.money(m.current.total), LedgerUiMapper.money(m.previous.total), id)
        }
    }

    // ---------------------------------------------------------------- When

    /** This month by day of the week, Monday first: each the sum of its days, so the seven add up to the month. */
    private fun weekdays(): List<ChartItemUi> {
        val month = series.month
        val byDow = series.days.withIndex().groupBy({ month.atDay(it.index + 1).dayOfWeek }, { it.value })
        return DayOfWeek.entries.map { d ->
            item(d.getDisplayName(TextStyle.FULL, Locale.UK) + "s in " + label(month), merge(byDow[d].orEmpty()), "dow:$d")
                .let { it.copy(label = d.getDisplayName(TextStyle.SHORT, Locale.UK)) }
        }
    }

    private fun calendar(): CalendarUi {
        val month = series.month
        val cells = (1..month.lengthOfMonth()).map { d ->
            val f = series.days.getOrNull(d - 1)
            if (f == null) ChartItemUi(dayLabel(month.atDay(d)), UiMoney(0, currency), null) else item(dayLabel(month.atDay(d)), f, "day")
        }
        val levels = HeatScale.levels(cells.map { it.amount.minor })
        return CalendarUi(month, series.days.size, cells, levels, LedgerUiMapper.money(merge(series.days).total))
    }

    private fun hours(): List<ChartItemUi> {
        val byHour = all.timing.byHour
        if (byHour.all { it.lines.isEmpty() }) return emptyList()
        return byHour.mapIndexed { h, f -> item(String.format(Locale.ROOT, "%02d:00", h), f, "hour") }
    }

    // ---------------------------------------------------------------- Money in and out, trends

    private fun flows(): List<MonthFlowUi> = series.months.map { m ->
        val name = label(m.month)
        MonthFlowUi(
            month = m.month,
            moneyIn = item("Money in, $name", m.moneyIn, "in"),
            // The month view's money out (before refunds) and fees, so the bar is the figure Home shows.
            spent = item("Money out, $name", m.moneyOut, "out"),
            fees = item("Fees, $name", m.fees, "fee"),
            // What went out, money out and fees together, so the "out" bar opens entries that add up to it.
            outAll = item("Out, $name", merge(listOf(m.moneyOut, m.fees)), "outall"),
            refunds = item("Refunds, $name", m.refunds, "refund"),
            partial = m.partial,
            current = m.month == series.month,
        )
    }

    private fun trends(): List<TrendUi> = series.trends.map { t ->
        val name = categoryName(t.category) ?: t.category
        val months = t.byMonth.mapIndexed { i, f -> item("$name, " + label(series.months[i].month), f, "trend").copy(label = shortMonth(series.months[i].month)) }
        // The whole months before this one: neither the month running now nor one the history only partly covers.
        val whole = t.byMonth.indices.filter { i -> series.months[i].month != series.month && !series.months[i].partial }
        val average = if (whole.isEmpty()) null else {
            val sum = whole.fold(0L) { a, i -> Math.addExact(a, t.byMonth[i].total.minorUnits) }
            UiMoney(Math.floorDiv(Math.addExact(Math.multiplyExact(sum, 2L), whole.size.toLong()), 2L * whole.size), currency)
        }
        TrendUi(name, t.category, months, average)
    }

    companion object {
        /** How many categories or payees get a bar of their own before the rest are rolled up. */
        const val TOP = 6

        /** How many movers the "what moved" bars show. */
        const val TOP_MOVERS = 5

        // Labels of the rolled-up bars; the screen shows its own words for them, these title the entries page.
        const val EVERYTHING_ELSE = "Everything else"
        const val EVERYONE_ELSE = "Everyone else"
        const val UNNAMED_CATEGORY = "No category yet"
        const val UNNAMED_PAYEE = "No name on the message"
        const val UNNAMED_PAYER = "No payer named"
        const val EVERYONE_ELSE_PAID = "Everyone else who paid you"
    }
}

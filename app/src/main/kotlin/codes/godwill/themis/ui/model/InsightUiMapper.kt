package codes.godwill.themis.ui.model

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Cadence
import codes.godwill.themis.core.insights.Comparison
import codes.godwill.themis.core.insights.Confidence
import codes.godwill.themis.core.insights.CountNoun
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightKind
import codes.godwill.themis.core.insights.InsightContext
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.observations
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import codes.godwill.themis.core.engine.Figure as EngineFigure

/**
 * Builds [InsightsUi] from the core's results. Pure. Every amount is the core's; every list
 * behind an amount is the core's figure lines, so it adds up to the figure. A derived amount
 * (a difference, an average) opens the figures it was worked out from, each with its own total.
 *
 * [rowOf] gives the row for an entry; [subjectName] the owner's name for a merchant or person.
 */
object InsightUiMapper {

    /** Which section each kind of observation belongs to. Exhaustive, so a new kind fails to compile here. */
    fun section(kind: InsightKind): InsightSection = when (kind) {
        InsightKind.TOP_SHARE -> InsightSection.WHERE_IT_GOES
        InsightKind.MOVER_VS_PREVIOUS, InsightKind.MOVER_VS_AVERAGE -> InsightSection.CHANGES
        InsightKind.HABIT_TREND -> InsightSection.HABITS
        InsightKind.LATE_NIGHT, InsightKind.WEEKEND -> InsightSection.TIMING
        InsightKind.FEES, InsightKind.AVOIDABLE_FEES -> InsightSection.MOVING_MONEY_COST
        InsightKind.WALLET_TOP_UPS, InsightKind.WALLET_LASTS -> InsightSection.WALLET_FUNDING
        InsightKind.RECURRING_NEW, InsightKind.RECURRING_CHANGED_PRICE, InsightKind.RECURRING_STOPPED -> InsightSection.RECURRING
        InsightKind.UNUSUAL_PAYMENT, InsightKind.FIRST_TIME_RECIPIENT, InsightKind.FAILED_RUN, InsightKind.FLAGGED_INCOMING -> InsightSection.STANDS_OUT
        InsightKind.UNEXPLAINED_BALANCE, InsightKind.CATEGORISED_SHARE, InsightKind.REVIEW_WAITING -> InsightSection.COMPLETENESS
        InsightKind.TOP_PERSON -> InsightSection.PEOPLE
        InsightKind.FOREIGN_CURRENCY -> InsightSection.PLACES
    }

    fun confidence(c: Confidence): ConfidenceUi = when (c) {
        Confidence.LOW -> ConfidenceUi.LOW
        Confidence.MEDIUM -> ConfidenceUi.MEDIUM
        Confidence.HIGH -> ConfidenceUi.HIGH
    }

    fun noun(n: CountNoun): CountNounUi = when (n) {
        CountNoun.ITEMS -> CountNounUi.ITEMS
        CountNoun.TIMES -> CountNounUi.TIMES
        CountNoun.PAYMENTS -> CountNounUi.PAYMENTS
        CountNoun.WEEKEND_DAYS -> CountNounUi.WEEKEND_DAYS
        CountNoun.WEEKDAYS -> CountNounUi.WEEKDAYS
        CountNoun.FAILED_ATTEMPTS -> CountNounUi.FAILED_ATTEMPTS
        CountNoun.OCCASIONS -> CountNounUi.OCCASIONS
    }

    fun cadence(c: Cadence): CadenceUi = when (c) {
        Cadence.WEEKLY -> CadenceUi.WEEKLY
        Cadence.MONTHLY -> CadenceUi.MONTHLY
    }

    /**
     * The name a subject shows: a category's name from the tree (or, for one of the owner's own
     * categories, the name [subjectName] gives), or the owner's name for a merchant or person.
     */
    fun subject(s: InsightValue.Subject, subjectName: (InsightValue.Subject) -> String?): ValueUi.Subject = when (s.dimension) {
        Dimension.TOP_CATEGORY -> ValueUi.Subject(topName(s.id, subjectName), SubjectKind.CATEGORY)
        Dimension.LEAF_CATEGORY -> ValueUi.Subject(Categories.byId(s.id)?.name ?: subjectName(s) ?: Categories.display(s.id), SubjectKind.CATEGORY)
        Dimension.MERCHANT -> ValueUi.Subject(subjectName(s), SubjectKind.MERCHANT)
        Dimension.PERSON -> ValueUi.Subject(subjectName(s), SubjectKind.PERSON)
    }

    /** A top-level category's name: a built-in group's, else (an own category on its own line) the data layer's. */
    private fun topName(id: String, subjectName: (InsightValue.Subject) -> String?): String =
        Categories.groupName(id) ?: subjectName(InsightValue.Subject(Dimension.TOP_CATEGORY, id)) ?: Categories.display(id)

    /** What a placeholder's figure is, when it is one of the figures a derived value comes from. */
    private val GROUP_LABELS = mapOf(
        "current" to EntryGroupLabel.CURRENT,
        "previous" to EntryGroupLabel.PREVIOUS,
        "baseline" to EntryGroupLabel.BASELINE,
    )

    /** Every entry key an [AllInsights] names, so the caller can build their rows. */
    fun keys(all: AllInsights, headline: List<Insight> = emptyList()): Set<TransactionKey> =
        (all.figures() + headline.flatMap { i -> i.values.values.flatMap(::figuresOf) }).flatMap { f -> f.lines.map { it.key } }.toSet()

    private fun figuresOf(v: InsightValue): List<EngineFigure> = when (v) {
        is InsightValue.Amount -> listOf(v.figure)
        is InsightValue.Derived -> v.from
        else -> emptyList()
    }

    fun map(
        all: AllInsights,
        headline: List<Insight>,
        rowOf: (TransactionKey) -> TransactionRowUi?,
        subjectName: (InsightValue.Subject) -> String?,
    ): InsightsUi = Builder(all, rowOf, subjectName).build(headline)

    private class Builder(
        val all: AllInsights,
        val rowOf: (TransactionKey) -> TransactionRowUi?,
        val subjectName: (InsightValue.Subject) -> String?,
    ) {
        val figures = LinkedHashMap<String, EntryFigureUi>()

        fun build(headline: List<Insight>): InsightsUi {
            // Each list numbers its own repeats, so a headline observation has the same ID as in its section.
            val observed = HashMap<String, Int>().let { seen -> observations(all).map { observation(it, seen) } }
            val headlineUi = HashMap<String, Int>().let { seen -> headline.map { observation(it, seen) } }
            val bySection = observed.groupBy { it.section }
            val sections = InsightSection.entries.map { s ->
                val obs = bySection[s].orEmpty()
                when (s) {
                    InsightSection.WHERE_IT_GOES -> InsightSectionUi(s, obs, lists = listOfNotNull(categories()))
                    InsightSection.HABITS -> InsightSectionUi(s, obs, lists = listOfNotNull(habits()))
                    InsightSection.TIMING -> InsightSectionUi(s, obs, charts = charts())
                    InsightSection.PEOPLE -> InsightSectionUi(s, obs, lists = listOfNotNull(people()))
                    InsightSection.PURPOSES -> InsightSectionUi(s, obs, lists = listOfNotNull(purposes()))
                    InsightSection.PLACES -> InsightSectionUi(s, obs, lists = listOfNotNull(places()))
                    InsightSection.COMPLETENESS -> {
                        val c = all.completeness
                        val any = c.categorised.lines.isNotEmpty() || c.uncategorised.lines.isNotEmpty()
                        InsightSectionUi(s, obs, coverageBp = c.categorisedShareBp.takeIf { any })
                    }
                    else -> InsightSectionUi(s, obs)
                }
            }
            val useful = UsefulUiMapper.map(all.useful, InsightContext.date(all.asOfMs)) { id ->
                val dimension = if (id.startsWith("p:")) Dimension.PERSON else Dimension.MERCHANT
                subjectName(InsightValue.Subject(dimension, id))
            }
            useful(useful)
            val charts = all.series?.let { s -> InsightChartsMapper(all, s, subjectName, ::register).build() }
            return InsightsUi(all.month, all.daysOfHistory, headlineUi, sections, figures, useful, charts)
        }

        /**
         * Every figure a useful card can open, under the card's own ID, so a tap on any of them
         * opens its entries like any other figure. Each is one group of the core's lines, so the
         * list adds up to the figure shown on the card.
         */
        fun useful(u: UsefulUi) {
            val titles = LinkedHashMap<String, FigureTitle>()
            u.pace?.let { p -> titles[p.outFigureId] = FigureTitle.Useful(if (p.payday) UsefulFigureKind.PACE_PAYDAY else UsefulFigureKind.PACE_MONTH) }
            u.comingUp.forEach { d -> titles[d.figureId] = FigureTitle.Useful(UsefulFigureKind.COMING_UP, name = d.name) }
            u.feeRoutes?.routes?.forEach { r -> titles[r.figureId] = FigureTitle.Useful(UsefulFigureKind.FEE_ROUTE, route = r.route) }
            u.headsUp?.twice?.forEach { t -> titles[t.figureId] = FigureTitle.Useful(UsefulFigureKind.CHARGED_TWICE, name = t.name) }
            // What the card itself showed, where it is one payment and the list is several.
            val onCard = HashMap<String, UiMoney>()
            u.comingUp.forEach { d -> onCard[d.figureId] = d.usual }
            u.headsUp?.twice?.forEach { t -> onCard[t.figureId] = t.amount }
            for ((id, f) in u.figures) {
                val title = titles[id] ?: continue
                val total = f.total.money()
                figures[id] = EntryFigureUi(id, title, total, derived = false, groups = listOf(group(null, f)), cardFigure = onCard[id]?.takeIf { it != total })
            }
        }

        fun observation(i: Insight, seenIds: HashMap<String, Int>): ObservationUi {
            val base = digest(
                buildString {
                    append(i.kind).append('|').append(i.template).append('|')
                    i.values.toSortedMap().forEach { (k, v) ->
                        append(k).append('=')
                        when (v) {
                            is InsightValue.Subject -> append(v.dimension).append(':').append(v.id)
                            is InsightValue.Amount -> append(lineKey(v.figure))
                            is InsightValue.Derived -> v.from.forEach { append(lineKey(it)).append(';') }
                            else -> append(v.javaClass.simpleName)
                        }
                        append('|')
                    }
                },
            )
            // Two observations with the same content (rare) keep distinct IDs, in order.
            val n = seenIds.getOrDefault(base, 0)
            seenIds[base] = n + 1
            val id = if (n == 0) base else "$base.$n"
            val values = i.values.mapValues { (name, v) -> value(id, name, v, i.values) }
            return ObservationUi(
                id = id,
                section = section(i.kind),
                template = i.template,
                values = values,
                confidence = confidence(i.basis.confidence),
                isComparison = i.basis.comparison != Comparison.NONE,
                daysOfHistory = i.basis.daysOfHistory,
                entries = i.basis.entries,
                cause = ConfidenceCauses.of(i.basis),
            )
        }

        fun value(observationId: String, name: String, v: InsightValue, siblings: Map<String, InsightValue>): ValueUi = when (v) {
            is InsightValue.Amount -> {
                val id = register(FigureTitle.Observation(observationId, name), "o:$observationId:$name", v.figure.total.money(), derived = false, listOf(null to v.figure))
                ValueUi.Money(v.figure.total.money(), id)
            }
            is InsightValue.Derived -> {
                val groups = derivedGroups(name, v, siblings)
                val id = register(FigureTitle.Observation(observationId, name), "o:$observationId:$name", v.amount.money(), derived = true, groups)
                ValueUi.Money(v.amount.money(), id, derived = true)
            }
            is InsightValue.Count -> ValueUi.Count(v.count, v.noun?.let(::noun))
            is InsightValue.Share -> ValueUi.Share(v.bp)
            is InsightValue.Days -> ValueUi.Days(v.days)
            is InsightValue.Date -> ValueUi.Date(v.date)
            is InsightValue.Every -> ValueUi.Every(cadence(v.cadence))
            is InsightValue.CurrencyCode -> ValueUi.Currency(v.code)
            is InsightValue.Subject -> subject(v, subjectName)
            is InsightValue.Messages -> ValueUi.Messages(v.keys.size)
        }

        /** Labels each figure a derived value comes from by the sibling placeholder that holds it. */
        fun derivedGroups(name: String, v: InsightValue.Derived, siblings: Map<String, InsightValue>): List<Pair<EntryGroupLabel?, EngineFigure>> {
            when (name) {
                "usual" -> return v.from.map { EntryGroupLabel.REFERENCE to it }
                // Many small figures, one per day: one list of the fees it is based on.
                "one_send" -> return listOf(EntryGroupLabel.RECENT_FEES to merge(v.from))
            }
            return v.from.map { f ->
                val holder = siblings.entries.firstOrNull { (_, s) -> s is InsightValue.Amount && s.figure == f }?.key
                (holder?.let { GROUP_LABELS[it] }) to f
            }
        }

        fun merge(figures: List<EngineFigure>): EngineFigure {
            val currency = figures.firstOrNull()?.total?.currency ?: all.currency
            return EngineFigure.of(currency, figures.flatMap { it.lines })
        }

        fun register(
            title: FigureTitle,
            prefix: String,
            total: UiMoney,
            derived: Boolean,
            groups: List<Pair<EntryGroupLabel?, EngineFigure>>,
        ): String {
            val id = digest(prefix + "|" + groups.joinToString(";") { lineKey(it.second) })
            if (id in figures) return id
            figures[id] = EntryFigureUi(
                id = id,
                title = title,
                total = total,
                derived = derived,
                groups = groups.map { (label, f) -> group(label, f) },
            )
            return id
        }

        fun group(label: EntryGroupLabel?, f: EngineFigure): EntryGroupUi {
            val total = f.total.minorUnits
            // A line per entry, in the figure's order; the same entry twice is shown once with its sum.
            val byKey = LinkedHashMap<TransactionKey, Long>()
            f.lines.forEach { l -> byKey[l.key] = Math.addExact(byKey[l.key] ?: 0L, l.amount.minorUnits) }
            var missing = 0
            val lines = byKey.mapNotNull { (key, minor) ->
                val row = rowOf(key)
                if (row == null) { missing++; return@mapNotNull null }
                EntryLineUi(row, UiMoney(minor, f.total.currency), shareBp(minor, total))
            }.sortedByDescending { it.row.occurredAtMs }
            return EntryGroupUi(label, f.total.money(), lines, missing)
        }

        fun bar(kind: BarListKind, label: String?, f: EngineFigure, shareBp: Int, note: UiMoney? = null, count: Int? = null, typical: UiMoney? = null): BarUi =
            BarUi(
                label = label,
                amount = f.total.money(),
                shareBp = shareBp,
                figureId = register(FigureTitle.Bar(kind, label), "b:$kind:${label.orEmpty()}", f.total.money(), derived = false, listOf(null to f)),
                note = note,
                count = count,
                typical = typical,
            )

        fun categories(): BarListUi? {
            val bars = all.whereItGoes.groups[Dimension.TOP_CATEGORY].orEmpty().filter { it.current.total.minorUnits > 0 }.map { g ->
                bar(BarListKind.CATEGORIES, g.group?.let { topName(it, subjectName) }, g.current, g.shareBp)
            }
            return BarListUi(BarListKind.CATEGORIES, bars).takeIf { bars.isNotEmpty() }
        }

        fun habits(): BarListUi? {
            val bars = all.habits.byDimension[Dimension.MERCHANT].orEmpty()
                .filter { it.all.total.minorUnits > 0 }
                .sortedWith(compareByDescending<codes.godwill.themis.core.insights.Habit> { it.count }.thenByDescending { it.all.total.minorUnits })
                .take(LIST_LIMIT)
                .map { h ->
                    bar(
                        BarListKind.HABITS, subjectName(InsightValue.Subject(Dimension.MERCHANT, h.group)), h.all, 0,
                        count = h.count, typical = h.typical.total.money(),
                    )
                }
            return BarListUi(BarListKind.HABITS, bars).takeIf { bars.isNotEmpty() }
        }

        fun people(): BarListUi? {
            val bars = all.people.byTotal.filter { it.all.total.minorUnits > 0 }.take(LIST_LIMIT).map { p ->
                bar(BarListKind.PEOPLE, subjectName(InsightValue.Subject(Dimension.PERSON, p.person)), p.all, 0, count = p.count)
            }
            return BarListUi(BarListKind.PEOPLE, bars).takeIf { bars.isNotEmpty() }
        }

        fun purposes(): BarListUi? {
            val bars = all.purposes.byPurpose[Dimension.TOP_CATEGORY].orEmpty().filter { it.spent.total.minorUnits > 0 }.map { p ->
                bar(
                    BarListKind.PURPOSES, p.purpose?.let { topName(it, subjectName) }, p.spent, p.shareBp,
                    note = p.noted.total.takeIf { it.minorUnits > 0 }?.money(),
                )
            }
            return BarListUi(BarListKind.PURPOSES, bars).takeIf { bars.isNotEmpty() }
        }

        fun places(): BarListUi? {
            val bars = all.places.cardPlaces.filter { it.spent.total.minorUnits > 0 }.take(LIST_LIMIT).map { p ->
                bar(BarListKind.PLACES, listOfNotNull(p.location, p.country).joinToString(", ").ifEmpty { null }, p.spent, 0, count = p.spent.lines.size)
            }
            return BarListUi(BarListKind.PLACES, bars).takeIf { bars.isNotEmpty() }
        }

        fun charts(): List<SmallChartUi> {
            val t = all.timing
            val week = DayOfWeek.entries.map { d ->
                val f = t.byDayOfWeek[d] ?: EngineFigure.of(all.currency, emptyList())
                val label = d.getDisplayName(TextStyle.SHORT, Locale.UK)
                BarUi(label, f.total.money(), 0, if (f.lines.isEmpty()) null else register(FigureTitle.Bar(null, label), "w:$d", f.total.money(), false, listOf(null to f)))
            }
            val hours = t.byHour.mapIndexed { h, f ->
                BarUi("%02d".format(h), f.total.money(), 0, null)
            }
            return buildList {
                if (week.any { it.amount.minor > 0 }) add(SmallChartUi(SmallChartKind.DAY_OF_WEEK, week))
                if (hours.any { it.amount.minor > 0 }) add(SmallChartUi(SmallChartKind.HOUR_OF_DAY, hours))
            }
        }

        fun codes.godwill.themis.core.Money.money(): UiMoney = LedgerUiMapper.money(this)
    }

    /** A line's part of its group, in basis points; zero when either is not positive. */
    fun shareBp(part: Long, whole: Long): Int {
        if (whole <= 0 || part <= 0) return 0
        return ((part.toBigInteger() * 20_000.toBigInteger() + whole.toBigInteger()) / (whole.toBigInteger() * 2.toBigInteger())).toInt()
    }

    private fun lineKey(f: EngineFigure): String = f.lines.joinToString(",") { "${it.key.value}=${it.amount.minorUnits}" }

    /** A short one-way digest, so an ID never carries a key or a name. */
    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(10).joinToString("") { "%02x".format(it) }

    private const val LIST_LIMIT = 5
}

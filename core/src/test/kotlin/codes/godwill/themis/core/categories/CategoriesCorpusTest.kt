package codes.godwill.themis.core.categories

import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.parsers.Parsers
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Parsers, engine and categories over the owner's real messages, with empty memory. Skipped
 * wherever the private settings file is absent. Prints entry counts, rule names and category IDs
 * only: never a merchant, a person, an amount or a share of value. Value shares are pinned
 * privately through [PrivateCorpus.pin], which prints only "recorded", "matches" or the names of
 * the counts that changed.
 */
class CategoriesCorpusTest {

    @Test
    fun `the corpus categorises with empty memory`() {
        val settings = PrivateCorpus.settings()
        assumeTrue(settings != null, "No private settings on this machine.")
        settings!!

        lateinit var ledger: Ledger
        PrivateCorpus.check("the corpus becomes a ledger") {
            val classifier = Parsers.classifier(KeyMaker(settings.keySecret))
            val events: List<ParsedEvent> =
                PrivateCorpus.load(settings).mapNotNull { (classifier.classify(it)?.outcome as? Outcome.Event)?.event }
            val own = OwnIdentity(
                airtelNumber = settings.text("own.airtel.number"),
                absaEnding = settings.text("own.absa.account.ending"),
                names = settings.text("own.names")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            )
            ledger = LedgerEngine().build(events, own)
        }

        val memory = CategoryMemory.EMPTY
        lateinit var counts: Map<String, Int>
        PrivateCorpus.check("categorising") {
            val results = ledger.entries.map { it to categorise(it, memory) }
            val out = sortedMapOf<String, Int>()
            out["entries"] = results.size
            for (rule in CategoryRule.values()) out["rule.${rule.name.lowercase()}"] = results.count { it.second.rule == rule }
            for (group in CategoryTree.groups) {
                out["group.${group.id.value}"] = results.count { it.second.category?.group == group.id }
            }
            out["group.none"] = results.count { it.second.category == null }
            for (t in listOf(Treatment.SPENDING, Treatment.INCOME)) {
                out["${t.name.lowercase()}.entries"] = results.count { it.first.treatment == t }
                out["${t.name.lowercase()}.categorised"] = results.count { it.first.treatment == t && it.second.category != null }
            }

            // Share of shilling spending value with a category, in basis points.
            val spending = results.filter { it.first.treatment == Treatment.SPENDING && it.first.amount.currency == "KES" }
            val total = spending.sumOf { it.first.amount.minorUnits }
            val known = spending.filter { it.second.category != null }.sumOf { it.first.amount.minorUnits }
            out["spending.value_categorised_bp"] = if (total == 0L) 10_000 else (known * 10_000 / total).toInt()

            val plan = firstRunPlan(ledger.entries, memory)
            out["first_run.groups"] = plan.groups.size
            out["first_run.groups.people"] = plan.groups.count { it.counterparty.kind == CounterpartyKind.PERSON }
            out["first_run.unnamed_entries"] = plan.unnamed.size
            out["first_run.coverage_top0_bp"] = plan.coverageAfter(0)
            out["first_run.coverage_top10_bp"] = plan.coverageAfter(10)
            out["first_run.coverage_top20_bp"] = plan.coverageAfter(20)
            out["first_run.coverage_all_groups_bp"] = plan.coverageAfter(plan.groups.size)
            out["first_run.groups_for_90pct"] = (0..plan.groups.size).firstOrNull { plan.coverageAfter(it) >= 9_000 } ?: -1
            out["first_run.unnamed_value_bp"] = if (plan.spending.minorUnits == 0L) 0 else
                (plan.unnamedTotal.minorUnits * 10_000 / plan.spending.minorUnits).toInt()

            // How many prompts a fresh install would raise on the whole history, long after it.
            val latest = ledger.entries.maxOfOrNull { it.occurredAtMs } ?: 0L
            out["prompts.fresh_install"] = prompts(ledger.entries, memory, PromptHistory(), latest + 24 * 60 * 60_000L, { null }).prompts.size

            // Uncategorised spending value by who it went to, in basis points of all spending.
            fun share(of: List<Pair<codes.godwill.themis.core.engine.LedgerEntry, CategoryResult>>) =
                if (total == 0L) 0 else (of.sumOf { it.first.amount.minorUnits } * 10_000 / total).toInt()
            val unknown = spending.filter { it.second.category == null }
            out["uncategorised_value.people_bp"] = share(unknown.filter { it.second.counterparty?.kind == CounterpartyKind.PERSON })
            out["uncategorised_value.merchants_bp"] = share(unknown.filter { it.second.counterparty?.kind == CounterpartyKind.MERCHANT })
            out["first_run.groups.merchants"] = plan.groups.count { it.counterparty.kind == CounterpartyKind.MERCHANT }

            // Where the uncategorised spending comes from, by account and kind.
            spending.filter { it.second.category == null }
                .groupingBy { "uncategorised.${it.first.account.name.lowercase()}.${it.first.kind.name.lowercase()}" }
                .eachCount().forEach { (k, v) -> out[k] = v }
            // Which categories the rules gave, by leaf.
            results.mapNotNull { it.second.category }.groupingBy { "category.${it.value}" }.eachCount().forEach { (k, v) -> out[k] = v }

            // Value shares (names ending "_bp") say how money is spread, so they are pinned below but
            // never printed. Only plain entry counts are printed.
            for ((k, v) in out) if (!k.endsWith("_bp")) println("categories count: $k=$v")
            counts = out
        }

        PrivateCorpus.check("every entry got exactly one rule and transfers are transfers") {
            assertEquals(counts.getValue("entries"), CategoryRule.values().sumOf { counts.getValue("rule.${it.name.lowercase()}") })
            assertTrue(ledger.entries.filter { it.treatment == Treatment.TRANSFER }.all { categorise(it, memory).category == CategoryTree.TRANSFERS })
        }

        PrivateCorpus.check("categorising is deterministic") {
            assertEquals(ledger.entries.map { categorise(it, memory) }, ledger.entries.map { categorise(it, memory) })
        }

        // Records on the first run, then fails on any change. To accept an intended change, delete the
        // pin.categories.empty_memory. lines from the private notes file.
        PrivateCorpus.pin(settings, "categories.empty_memory", counts)
    }
}

package codes.godwill.themis.core.insights

import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.parsers.Parsers
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Parsers, engine and every insight over the owner's real messages, with the default categories
 * and merchants. Skipped wherever the private settings file is absent. Prints counts, kinds and
 * confidence levels only: never a name, a merchant, an amount, a date or a share of value. Shares
 * (the `_bp` counts) are pinned privately with the rest, and never printed.
 */
class InsightsCorpusTest {

    @Test
    fun `every insight over the corpus traces to entries, and the counts are pinned`() {
        val settings = PrivateCorpus.settings()
        assumeTrue(settings != null, "No private settings on this machine.")
        settings!!

        lateinit var events: List<ParsedEvent>
        lateinit var failed: List<FailedAttempt>
        lateinit var own: OwnIdentity
        PrivateCorpus.check("the corpus parses") {
            val classifier = Parsers.classifier(KeyMaker(settings.keySecret))
            val classified = PrivateCorpus.load(settings).mapNotNull { m -> classifier.classify(m)?.let { m to it } }
            events = classified.mapNotNull { (it.second.outcome as? Outcome.Event)?.event }
            failed = classified.filter { (_, c) ->
                val o = c.outcome
                o is Outcome.Ignored && (o.template.value == "airtel.failed" || o.template.value == "airtel.wrong_pin")
            }.map { (m, c) -> FailedAttempt(c.key, m.sentAtMs ?: m.receivedAtMs) }
            own = OwnIdentity(
                airtelNumber = settings.text("own.airtel.number"),
                absaEnding = settings.text("own.absa.account.ending"),
                names = settings.text("own.names")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            )
        }
        lateinit var ledger: Ledger
        PrivateCorpus.check("the engine runs") { ledger = LedgerEngine().build(events, own) }

        lateinit var all: AllInsights
        lateinit var obs: List<Insight>
        lateinit var head: List<Insight>
        var asOf = 0L
        var elapsedMs = 0L
        PrivateCorpus.check("the insights run") {
            asOf = ledger.entries.maxOf { it.occurredAtMs }
            val t0 = System.nanoTime()
            all = Insights.compute(InsightInput(ledger, asOf, failedAttempts = failed))
            obs = observations(all)
            head = headline(obs, asOf)
            elapsedMs = (System.nanoTime() - t0) / 1_000_000
        }

        PrivateCorpus.check("every figure's keys resolve and sum") {
            var lines = 0
            for ((_, section) in all.sections()) lines += Fx.assertTraces(section, ledger)
            val keys = ledger.entries.map { it.key }.toSet()
            assertTrue(obs.all { o -> o.keys().all { it in keys } && o.placeholders().all { it in o.values } })
            println("insights corpus: entries=${ledger.entries.size} figureLines=$lines days=${all.daysOfHistory} ms=$elapsedMs")
        }

        PrivateCorpus.check("the same insights on a second run") {
            assertEquals(all, Insights.compute(InsightInput(ledger, asOf, failedAttempts = failed.reversed())))
        }

        lateinit var counts: Map<String, Int>
        PrivateCorpus.check("counting for the pin") {
            val c = sortedMapOf<String, Int>()
            fun conf(prefix: String, b: Basis) { c["$prefix.confidence.${b.confidence.name.lowercase()}"] = (c["$prefix.confidence.${b.confidence.name.lowercase()}"] ?: 0) + 1 }
            val w = all.whereItGoes
            conf("where", w.basis)
            for ((d, gs) in w.groups) {
                c["where.${d.name.lowercase()}.groups"] = gs.size
                gs.forEach { conf("where.${d.name.lowercase()}", it.basis) }
            }
            for ((d, hs) in all.habits.byDimension) {
                c["habits.${d.name.lowercase()}"] = hs.size
                hs.forEach { conf("habits", it.basis); c["habits.trend.${it.trend.name.lowercase()}"] = (c["habits.trend.${it.trend.name.lowercase()}"] ?: 0) + 1 }
            }
            conf("timing", all.timing.basis)
            c["timing.top_days"] = all.timing.topDaysOfMonth.size
            c["timing.approximate"] = all.timing.approximateTimes
            val f = all.movingMoneyCost
            conf("fees", f.basis)
            conf("fees.previous", f.basisPrevious)
            c["fees.lines"] = f.fees.lines.size
            c["fees.kinds"] = f.byKind.size
            c["fees.small_sends"] = f.smallSends.size
            c["fees.small_sends_unpriced"] = f.smallSendsUnpriced
            val wf = all.walletFunding
            conf("wallet", wf.basis)
            c["wallet.top_ups"] = wf.all.lines.size
            c["wallet.from_absa"] = wf.fromAbsa.lines.size
            c["wallet.still_lasting"] = wf.stillLasting
            for (r in all.recurring.charges) {
                conf("recurring", r.basis)
                val k = "recurring.${r.cadence.name.lowercase()}.${r.status.name.lowercase()}"
                c[k] = (c[k] ?: 0) + 1
            }
            c["recurring.total"] = all.recurring.charges.size
            c["changes.baseline_months"] = all.changes.baselineMonths
            for ((d, ms) in all.changes.vsPrevious) {
                c["changes.${d.name.lowercase()}"] = ms.size
                ms.forEach { conf("changes", it.basisPrevious) }
            }
            val s = all.standsOut
            conf("stands_out", s.basis)
            c["stands_out.unusual"] = s.unusual.size
            c["stands_out.first_time"] = s.firstTime.size
            c["stands_out.failed_available"] = if (s.failed.available) 1 else 0
            c["stands_out.failed_this_month"] = s.failed.thisMonth
            c["stands_out.failed_runs"] = s.failed.runs.size
            c["stands_out.flagged_incoming"] = s.flaggedIncoming.size
            c["people"] = all.people.byTotal.size
            all.people.byTotal.forEach { conf("people", it.basis) }
            conf("places", all.places.basis)
            c["places.card_places"] = all.places.cardPlaces.size
            c["places.card_without_place"] = all.places.cardWithoutPlace
            c["places.foreign_currencies"] = all.places.foreign.size
            conf("purposes", all.purposes.basis)
            all.purposes.byPurpose.forEach { (d, ps) -> c["purposes.${d.name.lowercase()}"] = ps.size }
            val comp = all.completeness
            conf("completeness", comp.basis)
            c["completeness.categorised_share_bp"] = comp.categorisedShareBp
            c["completeness.history_categorised_share_bp"] = comp.historyCategorisedShareBp
            c["completeness.accounts"] = comp.accounts.size
            c["completeness.review"] = comp.reviewTotal
            for (o in obs) c["observation.${o.kind.name.lowercase()}"] = (c["observation.${o.kind.name.lowercase()}"] ?: 0) + 1
            for (o in head) c["headline.${o.kind.name.lowercase()}"] = (c["headline.${o.kind.name.lowercase()}"] ?: 0) + 1
            c["fees.share_of_sent_bp"] = f.feeShareBp
            c["timing.late_night_share_bp"] = all.timing.lateNightShareBp
            // Counts only: a share of value is pinned below but never printed.
            c.filterKeys { !isValueShare(it) }.forEach { (k, v) -> println("insights count: $k=$v") }
            println("insights headline kinds: ${head.joinToString(" ") { "${it.kind}/${it.basis.confidence}" }}")
            counts = c
        }
        // Records on the first run, then fails on any change. Delete the pin.insights.results. lines to accept a change.
        PrivateCorpus.pin(settings, "insights.results", counts)
    }

    /** A count that is a share of value (parts per ten thousand of an amount): pinned, never printed. */
    private fun isValueShare(name: String): Boolean = name.endsWith("_bp")
}

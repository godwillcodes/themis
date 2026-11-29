package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.parsers.Parsers
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.time.Instant
import java.time.YearMonth
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * All parsers plus the engine over the owner's real messages. Skipped wherever the
 * private settings file is absent. Prints counts and enum names only, never a value.
 */
class LedgerCorpusTest {

    @Test
    fun `the corpus becomes a ledger in which every message has one place`() {
        val settings = PrivateCorpus.settings()
        assumeTrue(settings != null, "No private settings on this machine.")
        settings!!

        lateinit var events: List<ParsedEvent>
        lateinit var own: OwnIdentity
        PrivateCorpus.check("the corpus parses") {
            val classifier = Parsers.classifier(KeyMaker(settings.keySecret))
            events = PrivateCorpus.load(settings).mapNotNull { (classifier.classify(it)?.outcome as? Outcome.Event)?.event }
            own = OwnIdentity(
                airtelNumber = settings.text("own.airtel.number"),
                absaEnding = settings.text("own.absa.account.ending"),
                names = settings.text("own.names")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            )
            println(
                "ledger settings: airtelNumber=${own.airtelNumber != null} absaEnding=${own.absaEnding != null} " +
                    "names=${own.names.size}",
            )
        }

        val engine = LedgerEngine()
        lateinit var ledger: Ledger
        PrivateCorpus.check("the engine runs") { ledger = engine.build(events, own) }

        PrivateCorpus.check("counting") {
            println("ledger events=${events.size} entries=${ledger.entries.size}")
            ledger.entries.groupingBy { "${it.account} ${it.treatment}" }.eachCount().toSortedMap()
                .forEach { (k, v) -> println("ledger treatment: $k $v") }
            Treatment.values().forEach { t -> println("ledger treatment total: $t ${ledger.entries.count { it.treatment == t }}") }
            MatchBasis.values().forEach { b ->
                val of = ledger.transfers.filter { it.matchedBy == b }
                println("ledger transfers: $b twoSided=${of.count { !it.oneSided }} oneSided=${of.count { it.oneSided }}")
            }
            println("ledger gaps: ${ledger.gaps.size}")
            println("ledger uncounted messages: ${ledger.orphanEvidence.size}")
            ledger.orphanEvidence.groupingBy { "${it.reason} ${it.kind}" }.eachCount().toSortedMap()
                .forEach { (k, v) -> println("ledger uncounted: $k $v") }
            ReviewReason.values().forEach { r -> println("ledger review: $r ${ledger.review.count { it.reason == r }}") }
            println("ledger merged entries (more than one message): ${ledger.entries.count { it.messageKeys.size > 1 }}")
            println("ledger entries with aliases: ${ledger.entries.count { it.aliases.isNotEmpty() }}")
            println("ledger electricity entries with energy: ${ledger.entries.count { it.energyWh != null }}")
            val byTemplate = events.associate { it.messageKey to it.template.value }
            ledger.entries.filter { it.messageKeys.size > 1 }
                .groupingBy { e -> e.messageKeys.map { byTemplate[it] }.sortedBy { it }.joinToString("+") }
                .eachCount().toSortedMap().forEach { (k, v) -> println("ledger merge shape: $k $v") }
            println("ledger foreign currency entries: ${ledger.entries.count { it.amount.currency != "KES" }}")
            println("ledger refunds linked: ${ledger.entries.count { it.refundOf != null }}")
        }

        PrivateCorpus.check("exactly one pending hold merges with its settlement") {
            // Only a pending-hold merge gives an entry an alias. Pinned at one: a looser merchant
            // match (the first-word bug) or a stricter one would change it.
            assertEquals(1, ledger.entries.count { it.aliases.isNotEmpty() })
        }

        PrivateCorpus.check("every review item names its entries or messages, and they exist") {
            val keys = ledger.entries.map { it.key }.toSet()
            val uncounted = ledger.orphanEvidence.map { it.message }.toSet()
            assertTrue(ledger.review.all { it.entries.isNotEmpty() || it.messages.isNotEmpty() })
            assertTrue(ledger.review.all { item -> item.entries.all { it in keys } && item.messages.all { it in uncounted } })
            val oneSided = ledger.transfers.filter { it.oneSided }.mapNotNull { it.out ?: it.into }.toSet()
            assertEquals(oneSided, ledger.review.filter { it.reason == ReviewReason.ONE_SIDED_TRANSFER }.flatMap { it.entries }.toSet())
        }

        lateinit var pinned: Map<String, Int>
        PrivateCorpus.check("counting for the pin") {
            val byTemplate = events.associate { it.messageKey to it.template.value }
            val counts = sortedMapOf<String, Int>()
            counts["events"] = events.size
            counts["entries"] = ledger.entries.size
            for (account in listOf(Provider.AIRTEL_MONEY, Provider.ABSA)) for (t in Treatment.values()) {
                counts["treatment.${account.name.lowercase()}.${t.name.lowercase()}"] =
                    ledger.entries.count { it.account == account && it.treatment == t }
            }
            for (b in MatchBasis.values()) {
                counts["transfers.${b.name.lowercase()}.two_sided"] = ledger.transfers.count { it.matchedBy == b && !it.oneSided }
                counts["transfers.${b.name.lowercase()}.one_sided"] = ledger.transfers.count { it.matchedBy == b && it.oneSided }
            }
            counts["gaps"] = ledger.gaps.size
            // Where the gaps fall and which way they go, as counts and enum names only: a change in
            // ordering that moves, removes or invents a gap changes these.
            counts["gaps.negative"] = ledger.gaps.count { it.difference.minorUnits < 0 }
            counts["gaps.positive"] = ledger.gaps.count { it.difference.minorUnits > 0 }
            val entryByKey = ledger.entries.associateBy { it.key }
            ledger.gaps.groupingBy { g ->
                "gaps.between.${entryByKey.getValue(g.after).kind.name.lowercase()}.${entryByKey.getValue(g.before).kind.name.lowercase()}"
            }.eachCount().forEach { (k, v) -> counts[k] = v }
            counts["gaps.same_minute"] = ledger.gaps.count { g ->
                entryByKey.getValue(g.after).occurredAtMs / 60_000 == entryByKey.getValue(g.before).occurredAtMs / 60_000
            }
            for (r in UncountedReason.values()) counts["uncounted.${r.name.lowercase()}"] = ledger.orphanEvidence.count { it.reason == r }
            for (r in ReviewReason.values()) counts["review.${r.name.lowercase()}"] = ledger.review.count { it.reason == r }
            ledger.entries.filter { it.messageKeys.size > 1 }
                .groupingBy { e -> "merge." + e.messageKeys.map { byTemplate.getValue(it) }.sorted().joinToString("__") }
                .eachCount().forEach { (k, v) -> counts[k] = v }
            counts.forEach { (k, v) -> println("ledger count: $k=$v") }
            pinned = counts
        }
        // Records on the first run, then fails on any change. To accept an intended change, delete the
        // pin.ledger.engine. lines from the private notes file.
        PrivateCorpus.pin(settings, "ledger.engine", pinned)

        PrivateCorpus.check("every message key is in exactly one place") {
            val placed = ledger.entries.flatMap { it.messageKeys } + ledger.orphanEvidence.map { it.message }
            assertEquals(placed.size, placed.toSet().size)
            assertEquals(events.map { it.messageKey }.toSet(), placed.toSet())
        }

        PrivateCorpus.check("shuffled input gives an identical ledger") {
            val random = Random(781)
            repeat(5) { assertEquals(ledger, engine.build(events.shuffled(random), own)) }
            assertEquals(ledger, engine.build(events + events.reversed(), own))
        }

        PrivateCorpus.check("each two-message till payment is one entry with a merchant name") {
            val template: Map<MessageKey, String> = events.associate { it.messageKey to it.template.value }
            val tills = ledger.entries.filter { e ->
                e.messageKeys.size == 2 &&
                    e.messageKeys.map { template[it] }.toSet() == setOf("airtel.till_generic", "airtel.pay_account")
            }
            println("ledger two-message till merges: ${tills.size} named=${tills.count { !it.counterpartyName.isNullOrBlank() }}")
            assertEquals(58, tills.size)
            assertTrue(tills.all { !it.counterpartyName.isNullOrBlank() })
        }

        // The old "balance equation" check here added the gaps back and so held by construction. These
        // do not: the gap count, sign and position are pinned above, and each gap is checked on its own.
        PrivateCorpus.check("every Airtel Money entry prints a balance, and each gap is the break it claims") {
            val airtel = ledger.entries.filter { it.account == Provider.AIRTEL_MONEY }
            assertTrue(airtel.all { it.balanceAfter != null })
            fun delta(e: LedgerEntry): Money {
                val signed = if (e.kind == EventKind.RECEIPT) e.amount else -e.amount
                return signed - (e.fee ?: Money(0))
            }
            val index = airtel.withIndex().associate { it.value.key to it.index }
            for (gap in ledger.gaps) {
                val a = index.getValue(gap.after)
                val b = index.getValue(gap.before)
                assertEquals(a + 1, b, "a gap joins two neighbouring Airtel Money entries")
                assertTrue(gap.difference.minorUnits != 0L)
                assertEquals(airtel[b].balanceAfter!! - (airtel[a].balanceAfter!! + delta(airtel[b])), gap.difference)
            }
            // And every neighbouring pair without a gap does add up.
            val gapped = ledger.gaps.map { it.before }.toSet()
            for (i in 1 until airtel.size) {
                if (airtel[i].key in gapped) continue
                assertEquals(airtel[i - 1].balanceAfter!! + delta(airtel[i]), airtel[i].balanceAfter!!)
            }
        }

        PrivateCorpus.check("each month's totals trace to entries that add up to them") {
            val byKey = ledger.entries.associateBy { it.key }
            val months = ledger.entries.map {
                YearMonth.from(Instant.ofEpochMilli(it.occurredAtMs).atZone(NAIROBI))
            }.toSortedSet()
            var figures = 0
            for (month in months) for ((currency, t) in totals(ledger, month).byCurrency) for ((name, figure) in t.figures()) {
                assertEquals(figure.lines.fold(Money(0, currency)) { a, l -> a + l.amount }, figure.total)
                for (line in figure.lines) {
                    val entry = byKey.getValue(line.key)
                    if (name != "fees" && name != "unexplainedBalanceChange") assertEquals(entry.amount, line.amount)
                }
                if (figure.lines.isNotEmpty()) figures++
            }
            println("ledger totals: months=${months.size} nonEmptyFigures=$figures")
        }

        PrivateCorpus.check("identity diagnostics") {
            val window = EngineSettings().matchWindowMs
            val debits = ledger.entries.filter {
                it.account == Provider.ABSA && it.kind == EventKind.ACCOUNT_DEBIT && it.counterpartyName == null
            }
            val receipts = ledger.entries.filter { it.account == Provider.AIRTEL_MONEY && it.kind == EventKind.RECEIPT }
            val matching = receipts.filter { r ->
                debits.any { d -> d.amount == r.amount && Math.abs(d.occurredAtMs - r.occurredAtMs) <= window }
            }
            println(
                "ledger identity: receipts=${receipts.size} recipientlessDebits=${debits.size} " +
                    "receiptsMatchingADebit=${matching.size} " +
                    "distinctSenderNamesAmongThem=${matching.mapNotNull { it.counterpartyName?.trim()?.uppercase() }.toSet().size} " +
                    "withNumber=${matching.count { it.counterpartyNumber != null }}",
            )
            // What configuring the one shared sender name would do. The name itself is never printed.
            val names = matching.mapNotNull { it.counterpartyName?.trim() }.toSet()
            if (own.names.isEmpty() && names.size == 1) {
                val trial = engine.build(events, own.copy(names = names.toList()))
                println(
                    "ledger identity trial: transfers=${trial.transfers.size} " +
                        MatchBasis.values().joinToString(" ") { b -> "$b=${trial.transfers.count { it.matchedBy == b }}" } +
                        " probable=${trial.entries.count { it.treatment == Treatment.PROBABLE_TRANSFER }} " +
                        "oneSidedTransfers=${trial.transfers.count { it.oneSided }}",
                )
            }
            // Why each orphan has no alert, as a coarse category only.
            for (o in ledger.orphanEvidence) {
                val e = events.single { it.messageKey == o.message }
                val t = e.sentAtMs ?: e.receivedAtMs
                val sameAmount = ledger.entries.filter { it.account == Provider.ABSA && it.amount == e.amount }
                val nearest = sameAmount.minOfOrNull { Math.abs(it.occurredAtMs - t) }
                val category = when {
                    nearest == null -> "no same-amount Absa entry"
                    nearest <= 60 * 60_000L -> "same-amount Absa entry within an hour"
                    nearest <= 24 * 60 * 60_000L -> "same-amount Absa entry within a day"
                    else -> "same-amount Absa entry more than a day away"
                }
                println("ledger uncounted detail: ${o.reason} ${o.kind} $category kinds=${sameAmount.map { it.kind }.toSortedSet()}")
            }
            val ending = own.absaEnding?.filter { it.isDigit() }.orEmpty()
            val payAccount = events.filter { it.template.value == "airtel.pay_account" }
            val ownRef = payAccount.filter { e ->
                ending.length >= 3 && e.accountReference?.filter { it.isDigit() }?.endsWith(ending) == true
            }
            println(
                "ledger paybill: payAccount=${payAccount.size} refEndsWithOwnEnding=${ownRef.size} " +
                    "ofThoseNamedAbsa=${ownRef.count { it.counterpartyName?.contains("absa", true) == true }} " +
                    "namedAbsaAny=${payAccount.count { it.counterpartyName?.contains("absa", true) == true }}",
            )
        }
    }
}

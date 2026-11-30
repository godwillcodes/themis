package codes.godwill.themis.core.digest

import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.StarterMap
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.Insights
import codes.godwill.themis.core.insights.headline
import codes.godwill.themis.core.parsers.Parsers
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The digest payload over the owner's real messages. Skipped wherever the private settings file
 * is absent. Like the audit, it looks for every private value in what would be sent: the owner's
 * own number, account ending and names from the settings, and from the export every person's
 * name and number, every account reference, provider ID and card location, and every merchant
 * that is not a public brand. It does so twice: with the default (no names) and with names on and
 * nothing opted in, where every named stand-in must be a public brand. Prints only "pass", the
 * payload's size in bytes and how many stand-ins were named.
 */
class DigestCorpusTest {

    @Test
    fun `the payload built from the real insights holds no private value`() {
        val settings = PrivateCorpus.settings()
        assumeTrue(settings != null, "No private settings on this machine.")
        settings!!

        lateinit var ledger: Ledger
        lateinit var own: OwnIdentity
        PrivateCorpus.check("the corpus parses and the engine runs") {
            val classifier = Parsers.classifier(KeyMaker(settings.keySecret))
            val events = PrivateCorpus.load(settings).mapNotNull { m -> (classifier.classify(m)?.outcome as? Outcome.Event)?.event }
            own = OwnIdentity(
                airtelNumber = settings.text("own.airtel.number"),
                absaEnding = settings.text("own.absa.account.ending"),
                names = settings.text("own.names")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            )
            ledger = LedgerEngine().build(events, own)
        }

        lateinit var json: String
        lateinit var named: DigestPayload
        PrivateCorpus.check("the digest payload builds") {
            val asOf = ledger.entries.maxOf { it.occurredAtMs }
            val all = Insights.compute(InsightInput(ledger, asOf))
            json = DigestPayload.build(all, headline(all, asOf)).toJson()
            // Names on, nothing opted in: only public brands may be named.
            named = DigestPayload.build(all, headline(all, asOf), shareable = emptySet(), nameBusinesses = true)
        }

        PrivateCorpus.check("with names on and nothing opted in, every named stand-in is a public brand") {
            for (f in named.fills.values.filterIsInstance<DigestFill.StandIn>()) {
                if (f.sharedName == null) continue
                assertFalse(f.isPerson)
                assertTrue(f.counterparty.value.startsWith("m:") && StarterMap.brand(f.counterparty.value.removePrefix("m:")) != null)
            }
        }

        PrivateCorpus.check("no private value is in either payload") {
            // The only four-digit runs a payload may hold are the year of its month and its days of history.
            fun scrub(j: String) = j.lowercase().replace(Regex("\"month\":\"[^\"]*\"|\"history_days\":\\d+"), "")
            val lower = scrub(json)
            val namedLower = scrub(named.toJson())
            val sentinels = HashSet<String>()
            fun add(s: String?, min: Int) {
                val t = s?.trim()?.lowercase() ?: return
                if (t.length >= min) sentinels += t
            }
            fun digits(s: String?) {
                val d = s.orEmpty().filter { it.isDigit() }
                if (d.length >= 4) {
                    sentinels += d
                    if (d.length >= 9) sentinels += d.takeLast(9)
                }
            }
            digits(settings.text("own.airtel.number"))
            digits(settings.text("own.absa.account.ending"))
            add(settings.text("own.absa.account.ending"), 4)
            own.names.forEach { n -> add(n, 3); n.split(' ').forEach { add(it, 4) } }
            for (e in ledger.entries) {
                digits(e.counterpartyNumber)
                add(e.accountReference, 4)
                digits(e.accountReference)
                e.ids.forEach { id -> if (id.any(Char::isDigit)) add(id, 6) }
                add(e.location, 6)
                val cp = CounterpartyId.of(e)
                if (cp?.kind == CounterpartyKind.PERSON) {
                    add(e.counterpartyName, 4)
                    add(cp.personName, 4)
                } else if (cp != null) {
                    val identity = cp.value.removePrefix("m:")
                    if (StarterMap.brand(identity) == null && (identity.contains(' ') || identity.length >= 8)) add(identity, 4)
                }
            }
            assertTrue(sentinels.size >= 10, "the scan has values to look for")
            for (s in sentinels) {
                assertFalse(lower.contains(s))
                assertFalse(namedLower.contains(s))
            }
            for (j in listOf(json, named.toJson())) {
                assertFalse(Regex("\\d{5,}").containsMatchIn(j))
                assertFalse(Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(j))
            }
        }
        println("digest corpus: pass bytes=${json.toByteArray(Charsets.UTF_8).size} named=${named.fills.values.count { it is DigestFill.StandIn && it.sharedName != null }}")
    }
}

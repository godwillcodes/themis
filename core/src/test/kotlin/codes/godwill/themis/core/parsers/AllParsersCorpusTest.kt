package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** All parsers together, over every real message. Prints counts only. */
class AllParsersCorpusTest {

    @Test
    fun `every message from an allowed sender is classified and nothing else is read`() {
        val settings = PrivateCorpus.settings()
        assumeTrue(settings != null, "No private settings on this machine.")
        lateinit var messages: List<RawMessage>
        PrivateCorpus.check("the export loads") { messages = PrivateCorpus.load(settings!!) }
        val classifier = Parsers.classifier(KeyMaker(settings!!.keySecret))
        val allowed = classifier.allowedSenders
        val results = messages.map { it to classifier.classify(it) }

        val counts = results.mapNotNull { it.second }.groupingBy { it.outcome::class.simpleName }.eachCount()
        println("all parsers: " + counts.entries.sortedBy { it.key }.joinToString { "${it.key} ${it.value}" })

        PrivateCorpus.check("every inbound message from an allowed sender gets an outcome") {
            val expected = messages.count { it.direction == Direction.INBOUND && it.normalisedSender in allowed }
            assertEquals(expected, results.count { it.second != null })
        }
        PrivateCorpus.check("no message from any other sender is read") {
            assertTrue(results.none { (m, r) -> r != null && m.normalisedSender !in allowed })
        }
        PrivateCorpus.check("nothing is unknown") {
            assertEquals(0, results.count { it.second?.outcome is Outcome.Unknown })
        }
        val events = results.mapNotNull { (it.second?.outcome as? Outcome.Event)?.event }
        PrivateCorpus.check("every Airtel electricity payment is to Kenya Power") {
            val bills = events.filter { it.template.value == "airtel.electricity" }
            assertTrue(bills.isNotEmpty())
            assertTrue(bills.all { it.counterpartyName?.lowercase()?.startsWith("kenya power") == true })
        }

        val byTemplate = results.mapNotNull { it.second?.outcome }.mapNotNull {
            when (it) {
                is Outcome.Event -> it.event.template.value
                is Outcome.Ignored -> it.template.value
                is Outcome.Sensitive -> it.template.value
                is Outcome.Unknown -> "unknown"
            }
        }.groupingBy { it }.eachCount().toSortedMap()
        val totals = listOf("Event", "Ignored", "Sensitive", "Unknown").associate { it.lowercase() to (counts[it] ?: 0) }
        PrivateCorpus.pin(settings, "all.outcomes", totals)
        PrivateCorpus.pin(settings, "all.templates", byTemplate)
    }

    /**
     * Evidence templates describe money another message already records. These counts show,
     * on the owner's data, that the other message does arrive: same amount, within ten minutes.
     */
    @Test
    fun `evidence messages have the movement they describe`() {
        val settings = PrivateCorpus.settings()
        assumeTrue(settings != null, "No private settings on this machine.")
        lateinit var events: List<ParsedEvent>
        PrivateCorpus.check("classifying every message") {
            val classifier = Parsers.classifier(KeyMaker(settings!!.keySecret))
            events = PrivateCorpus.load(settings).mapNotNull { (classifier.classify(it)?.outcome as? Outcome.Event)?.event }
        }
        fun of(template: String) = events.filter { it.template.value == template }
        fun near(a: ParsedEvent, b: ParsedEvent) =
            a.amount == b.amount && abs(a.receivedAtMs - b.receivedAtMs) <= 10 * 60 * 1000L
        fun matched(evidence: List<ParsedEvent>, movements: List<ParsedEvent>) =
            evidence.count { e -> movements.any { near(e, it) } }

        val mpesaReceived = of("absa.mpesa_received")
        val tokens = of("kplc.token")
        val pesalink = events.filter { it.provider == Provider.PESALINK }
        val absaMovements = events.filter {
            it.provider == Provider.ABSA && it.kind != EventKind.EVIDENCE_SENT && it.kind != EventKind.EVIDENCE_RECEIVED
        }
        val counts = sortedMapOf(
            "mpesa_received" to mpesaReceived.size,
            "mpesa_received_with_absa_credit" to matched(mpesaReceived, of("absa.account_credit")),
            "kplc_token" to tokens.size,
            "kplc_token_with_airtel_electricity" to matched(tokens, of("airtel.electricity")),
            "pesalink" to pesalink.size,
            "pesalink_with_absa_movement" to matched(pesalink, absaMovements),
        )
        println(
            "outcome evidence: absa.mpesa_received with an absa.account_credit ${counts["mpesa_received_with_absa_credit"]} of ${counts["mpesa_received"]}; " +
                "kplc.token with an airtel.electricity payment ${counts["kplc_token_with_airtel_electricity"]} of ${counts["kplc_token"]}; " +
                "pesalink with an Absa movement ${counts["pesalink_with_absa_movement"]} of ${counts["pesalink"]}"
        )
        // Each of these is evidence only because its movement arrives separately. If one ever
        // arrives alone, the kind must be reconsidered.
        PrivateCorpus.check("every absa.mpesa_received duplicates an account credit and is evidence") {
            assertEquals(mpesaReceived.size, counts["mpesa_received_with_absa_credit"])
            assertTrue(mpesaReceived.all { it.kind == EventKind.EVIDENCE_RECEIVED })
        }
        PrivateCorpus.check("every Kenya Power token duplicates an Airtel electricity payment and is evidence") {
            assertEquals(tokens.size, counts["kplc_token_with_airtel_electricity"])
            assertTrue(tokens.all { it.kind == EventKind.ELECTRICITY_TOKEN })
        }
        PrivateCorpus.check("every PesaLink notice has its Absa movement and is evidence") {
            assertEquals(pesalink.size, counts["pesalink_with_absa_movement"])
            assertTrue(pesalink.all { it.kind == EventKind.EVIDENCE_SENT || it.kind == EventKind.EVIDENCE_RECEIVED })
        }
        PrivateCorpus.pin(settings!!, "all.evidence", counts)
    }
}

package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.Classifier
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.Provider
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs the PesaLink and Kenya Power parsers over the owner's real messages.
 * Skipped wherever the private settings file is absent. Prints template names and counts only.
 */
class EvidenceCorpusTest {

    private val settings = PrivateCorpus.settings()

    @Test
    fun `every PesaLink and Kenya Power message is recognised`() {
        assumeTrue(settings != null, "No private settings on this machine.")
        lateinit var byTemplate: Map<String, Int>
        lateinit var totals: Map<String, Int>
        PrivateCorpus.check("PesaLink and Kenya Power messages parse") {
            val messages = PrivateCorpus.load(settings!!)
            val classifier = Classifier(listOf(PesaLinkParser(), KenyaPowerParser()), KeyMaker(settings.keySecret))
            val outcomes = messages.mapNotNull { classifier.classify(it)?.outcome }

            val events = outcomes.mapNotNull { (it as? Outcome.Event)?.event }
            byTemplate = events.groupingBy { it.template.value }.eachCount().toSortedMap()
            byTemplate.forEach { (template, count) -> println("$template: $count") }
            val unknown = outcomes.count { it is Outcome.Unknown }
            totals = sortedMapOf(
                "events" to events.size,
                "ignored" to outcomes.count { it is Outcome.Ignored },
                "sensitive" to outcomes.count { it is Outcome.Sensitive },
                "unknown" to unknown,
            )
            println("outcome totals: " + totals.entries.joinToString(" ") { "${it.key}=${it.value}" })

            assertEquals(0, unknown)
            assertTrue(events.all { it.amount != null })
            val tokens = events.filter { it.provider == Provider.KENYA_POWER }
            assertTrue(tokens.all { it.printedTime != null })
            // A misread date layout would put the printed time far from when the phone stored the message.
            assertTrue(
                tokens.all { event ->
                    val printed = event.printedTime!!.atZone(NAIROBI).toInstant()
                    Duration.between(printed, Instant.ofEpochMilli(event.receivedAtMs)).abs() <= Duration.ofDays(1)
                }
            )
        }
        PrivateCorpus.pin(settings!!, "evidence.templates", byTemplate)
        PrivateCorpus.pin(settings, "evidence.outcomes", totals)
    }
}
